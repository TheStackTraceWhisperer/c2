package catalyst.server.gateway.backend;

import catalyst.protocol.ProtocolConstants;
import catalyst.protocol.ServiceType;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.config.LoginServerProperties;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.EndpointTarget;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicClientCodecBuilder;
import io.netty.incubator.codec.quic.QuicSslContext;
import io.netty.incubator.codec.quic.QuicSslContextBuilder;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Singleton
public class BackendConnectionManager {

  public static final long CONNECT_TIMEOUT_MS = 3_000L;
  public static final long KEEPALIVE_INTERVAL_SECONDS = 10L;

  private final LoginServerProperties loginProperties;
  private final LobbyServerProperties lobbyProperties;
  private final BackendEndpointPool endpointPool;
  private final Map<EndpointKey, Future<QuicChannel>> connectionFutures = new ConcurrentHashMap<>();
  private Channel outboundDatagramChannel;

  @Inject
  public BackendConnectionManager(
      LoginServerProperties loginProperties,
      LobbyServerProperties lobbyProperties) {
    this(loginProperties, lobbyProperties, new BackendEndpointPool());
  }

  BackendConnectionManager(
      LoginServerProperties loginProperties,
      LobbyServerProperties lobbyProperties,
      BackendEndpointPool endpointPool) {
    this.loginProperties = Objects.requireNonNull(loginProperties, "loginProperties must not be null");
    this.lobbyProperties = Objects.requireNonNull(lobbyProperties, "lobbyProperties must not be null");
    this.endpointPool = Objects.requireNonNull(endpointPool, "endpointPool must not be null");
  }

  public void init(EventLoopGroup group) throws Exception {
    QuicSslContext clientSslContext = QuicSslContextBuilder.forClient()
      .trustManager(InsecureTrustManagerFactory.INSTANCE)
      .applicationProtocols(ProtocolConstants.ALPN_PROTOCOL)
      .build();

    ChannelHandler clientCodec = new QuicClientCodecBuilder()
      .sslContext(clientSslContext)
      .maxIdleTimeout(30, TimeUnit.SECONDS)
      .initialMaxData(10000000)
      .initialMaxStreamDataBidirectionalLocal(1000000)
      .initialMaxStreamDataBidirectionalRemote(1000000)
      .build();

    outboundDatagramChannel = new Bootstrap()
      .group(group)
      .channel(NioDatagramChannel.class)
      .handler(clientCodec)
      .bind(0)
      .sync()
      .channel();

    log.info("[BACKEND-CONN-MGR] Outbound QUIC datagram channel initialized.");
  }

  public EndpointTarget resolveEndpoint(short serviceId, GatewayClientSession session) {
    return switch (serviceId) {
      case ServiceType.AUTH -> resolvePooledEndpoint(
          ServiceType.AUTH, loginProperties.getHost(), loginProperties.getPort(), session);
      case ServiceType.LOBBY -> resolvePooledEndpoint(
          ServiceType.LOBBY, lobbyProperties.getHost(), lobbyProperties.getPort(), session);
      case ServiceType.WORLD -> (session != null) ? session.getWorldEndpoint() : null;
      case ServiceType.ZONE -> (session != null) ? session.getZoneEndpoint() : null;
      default -> null;
    };
  }

  private EndpointTarget resolvePooledEndpoint(
      short serviceId, String configuredHost, int port, GatewayClientSession session) {
    if (session != null) {
      for (Map.Entry<EndpointKey, Channel> entry : session.getBackendStreams().entrySet()) {
        EndpointKey key = entry.getKey();
        Channel ch = entry.getValue();
        if (key.serviceId() == serviceId && ch != null && ch.isActive()) {
          return new EndpointTarget(key.host(), key.port());
        }
      }
    }
    String selectedHost = endpointPool.selectHost(configuredHost);
    return new EndpointTarget(selectedHost, port);
  }

  public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
    EndpointKey key = new EndpointKey(serviceId, host, port);

    Future<QuicChannel> existingFuture = connectionFutures.get(key);
    if (existingFuture != null && existingFuture.isSuccess() && existingFuture.getNow().isActive()) {
      return existingFuture;
    }

    return connectionFutures.compute(key, (k, currentFuture) -> {
      if (currentFuture != null && (!currentFuture.isDone() || (currentFuture.isSuccess() && currentFuture.getNow().isActive()))) {
        return currentFuture;
      }
      return initiateConnection(key, eventLoop);
    });
  }

  private Future<QuicChannel> initiateConnection(EndpointKey key, EventLoop eventLoop) {
    Promise<QuicChannel> promise = eventLoop.newPromise();
    log.info("[BACKEND-CONN-MGR] Connecting to service {} at {}:{}...", key.serviceId(), key.host(), key.port());

    if (outboundDatagramChannel == null || !outboundDatagramChannel.isActive()) {
      connectionFutures.remove(key, promise);
      promise.setFailure(new IllegalStateException("Outbound QUIC datagram channel is not active"));
      return promise;
    }

    io.netty.util.concurrent.ScheduledFuture<?> timeoutFuture = scheduleConnectTimeout(key, eventLoop, promise);

    QuicChannel.newBootstrap(outboundDatagramChannel)
      .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) CONNECT_TIMEOUT_MS)
      .handler(new ChannelInboundHandlerAdapter() {
        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
          log.info("[BACKEND-CONN-MGR] Connection to service {} ({}:{}) closed. Evicting.",
            key.serviceId(), key.host(), key.port());
          connectionFutures.remove(key, promise);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
          log.error("[BACKEND-CONN-MGR] Error on service {} connection ({}:{}): {}",
            key.serviceId(), key.host(), key.port(), cause.getMessage());
          ctx.close();
        }
      })
      .remoteAddress(new InetSocketAddress(key.host(), key.port()))
      .connect()
      .addListener((Future<QuicChannel> future) -> handleConnectResult(key, promise, timeoutFuture, future));

    return promise;
  }

  private io.netty.util.concurrent.ScheduledFuture<?> scheduleConnectTimeout(
      EndpointKey key, EventLoop eventLoop, Promise<QuicChannel> promise) {
    return eventLoop.schedule(() -> {
      if (!promise.isDone()) {
        log.error("[BACKEND-CONN-MGR] Timed out connecting to service {} ({}:{}) after {}ms",
          key.serviceId(), key.host(), key.port(), CONNECT_TIMEOUT_MS);
        connectionFutures.remove(key, promise);
        promise.tryFailure(new TimeoutException(
          "Timed out connecting to service " + key.serviceId() + " at " + key.host() + ":" + key.port()));
      }
    }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
  }

  private void handleConnectResult(EndpointKey key, Promise<QuicChannel> promise,
                                   io.netty.util.concurrent.ScheduledFuture<?> timeoutFuture,
                                   Future<QuicChannel> future) {
    timeoutFuture.cancel(false);
    if (!future.isSuccess()) {
      log.error("[BACKEND-CONN-MGR] Failed connection to service {} ({}:{}): {}",
        key.serviceId(), key.host(), key.port(), future.cause().getMessage());
      connectionFutures.remove(key, promise);
      promise.tryFailure(future.cause());
      return;
    }
    QuicChannel ch = future.getNow();
    if (promise.trySuccess(ch)) {
      log.info("[BACKEND-CONN-MGR] Connected to service {} at {}:{}", key.serviceId(), key.host(), key.port());
      BackendKeepaliveStream.start(ch, key, KEEPALIVE_INTERVAL_SECONDS);
    } else {
      log.warn("[BACKEND-CONN-MGR] Closing late connection to service {} ({}:{}) after timeout",
        key.serviceId(), key.host(), key.port());
      ch.close();
    }
  }

  @PreDestroy
  public void stop() {
    connectionFutures.values().forEach(future -> {
      if (future.isSuccess() && future.getNow().isActive()) {
        future.getNow().close();
      }
    });
    connectionFutures.clear();
    if (outboundDatagramChannel != null) {
      outboundDatagramChannel.close();
    }
  }
}

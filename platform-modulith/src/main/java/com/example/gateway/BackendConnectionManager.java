package com.example.gateway;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.dto.PingMessage;
import com.example.common.protocol.MessageType;
import com.example.common.protocol.ProtocolConstants;
import com.example.common.protocol.ServiceType;
import com.example.config.LobbyServerProperties;
import com.example.config.LoginServerProperties;
import com.example.gateway.session.ClientSession;
import com.example.server.protocol.BackendEnvelope;
import com.example.server.protocol.BackendEnvelopeCodec;
import com.example.server.protocol.EndpointTarget;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.incubator.codec.quic.*;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class BackendConnectionManager {

  public static final long CONNECT_TIMEOUT_MS = 3_000L;
  public static final long KEEPALIVE_INTERVAL_SECONDS = 10L;

  public record EndpointKey(short serviceId, String host, int port) {}

  private final LoginServerProperties loginProperties;
  private final LobbyServerProperties lobbyProperties;
  private final Map<EndpointKey, Future<QuicChannel>> connectionFutures = new ConcurrentHashMap<>();
  private Channel outboundDatagramChannel;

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

  public EndpointTarget resolveEndpoint(short serviceId, ClientSession session) {
    return switch (serviceId) {
      case ServiceType.AUTH -> new EndpointTarget(loginProperties.getHost(), loginProperties.getPort());
      case ServiceType.LOBBY -> new EndpointTarget(lobbyProperties.getHost(), lobbyProperties.getPort());
      case ServiceType.WORLD -> (session != null) ? session.getWorldEndpoint() : null;
      case ServiceType.ZONE -> (session != null) ? session.getZoneEndpoint() : null;
      default -> null;
    };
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

    io.netty.util.concurrent.ScheduledFuture<?> timeoutFuture = eventLoop.schedule(() -> {
      if (!promise.isDone()) {
        log.error("[BACKEND-CONN-MGR] Timed out connecting to service {} ({}:{}) after {}ms",
          key.serviceId(), key.host(), key.port(), CONNECT_TIMEOUT_MS);
        connectionFutures.remove(key, promise);
        promise.tryFailure(new TimeoutException(
          "Timed out connecting to service " + key.serviceId() + " at " + key.host() + ":" + key.port()));
      }
    }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);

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
      .addListener((Future<QuicChannel> future) -> {
        timeoutFuture.cancel(false);
        if (future.isSuccess()) {
          QuicChannel ch = future.getNow();
          if (promise.trySuccess(ch)) {
            log.info("[BACKEND-CONN-MGR] Connected to service {} at {}:{}", key.serviceId(), key.host(), key.port());
            startKeepaliveStream(ch, key);
          } else {
            log.warn("[BACKEND-CONN-MGR] Closing late connection to service {} ({}:{}) after timeout",
              key.serviceId(), key.host(), key.port());
            ch.close();
          }
        } else {
          log.error("[BACKEND-CONN-MGR] Failed connection to service {} ({}:{}): {}",
            key.serviceId(), key.host(), key.port(), future.cause().getMessage());
          connectionFutures.remove(key, promise);
          promise.tryFailure(future.cause());
        }
      });

    return promise;
  }

  private void startKeepaliveStream(QuicChannel quicChannel, EndpointKey key) {
    quicChannel.createStream(QuicStreamType.BIDIRECTIONAL, new ChannelInitializer<QuicStreamChannel>() {
      @Override
      protected void initChannel(QuicStreamChannel ch) {
        ch.pipeline().addLast(
          new LengthFieldBasedFrameDecoder(ProtocolConstants.MAX_FRAME_LENGTH, 0, 4, 0, 4),
          new LengthFieldPrepender(4),
          new BackendEnvelopeCodec(),
          new IdleStateHandler(0, 0, KEEPALIVE_INTERVAL_SECONDS, TimeUnit.SECONDS),
          new SimpleChannelInboundHandler<BackendEnvelope>() {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, BackendEnvelope msg) {
              // Auto-released by SimpleChannelInboundHandler; PONG traffic keeps QUIC connection active.
              log.trace("[BACKEND-CONN-MGR] Keepalive PONG from service {} ({}:{}) msg={}",
                key.serviceId(), key.host(), key.port(), msg.messageId());
            }

            @Override
            public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
              if (evt instanceof IdleStateEvent && ctx.channel().isActive()) {
                byte[] bytes = ForySerializationProvider.get().serialize(
                  new PingMessage(System.currentTimeMillis(), "keepalive")
                );
                ByteBuf payloadBuf = ctx.alloc().buffer(bytes.length).writeBytes(bytes);
                BackendEnvelope envelope = new BackendEnvelope(
                  0L,
                  0L,
                  key.serviceId(),
                  MessageType.PING,
                  payloadBuf
                );
                ctx.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
                  if (!f.isSuccess()) {
                    log.debug("[BACKEND-CONN-MGR] Keepalive PING failed for service {} ({}:{}): {}",
                      key.serviceId(), key.host(), key.port(),
                      f.cause() != null ? f.cause().getMessage() : "unknown");
                  }
                });
              } else {
                super.userEventTriggered(ctx, evt);
              }
            }

            @Override
            public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
              log.debug("[BACKEND-CONN-MGR] Keepalive stream error for service {} ({}:{}): {}",
                key.serviceId(), key.host(), key.port(), cause.getMessage());
              ctx.close();
            }
          }
        );
      }
    }).addListener((Future<QuicStreamChannel> streamFuture) -> {
      if (!streamFuture.isSuccess()) {
        log.warn("[BACKEND-CONN-MGR] Failed to open keepalive stream for service {} ({}:{}): {}",
          key.serviceId(), key.host(), key.port(),
          streamFuture.cause() != null ? streamFuture.cause().getMessage() : "unknown");
      }
    });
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
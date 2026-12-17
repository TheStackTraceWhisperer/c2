package catalyst.client.sdk.net;


import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.handler.*;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.handler.InboundDispatchHandler;
import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.ClientEnvelopeCodec;
import catalyst.protocol.MessageType;
import catalyst.protocol.NettyFraming;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ProtocolConstants;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.TokenRefreshResponse;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.incubator.codec.quic.*;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

@Slf4j
@Singleton
public class QuicClient implements AutoCloseable {

  private final ClientConfiguration properties;
  @Getter private final ClientState state;
  @Getter private final IndexedPacketRouter router;

  private final LoginResponseHandler defaultLoginHandler;
  private final CharacterListResponseHandler defaultCharacterListHandler;
  private final CreateCharacterResponseHandler defaultCreateCharacterHandler;
  private final PongPacketHandler defaultPongHandler;
  private final SelectCharacterResponseHandler defaultSelectCharacterHandler;
  private final ReconnectResponseHandler defaultReconnectHandler;
  private final JoinWorldResponseHandler defaultJoinWorldHandler;
  private final ZoneTransferNotificationHandler defaultZoneTransferHandler;
  private final ZoneTransferRejectedNotificationHandler defaultZoneTransferRejectedHandler;
  private final PlayerMovementResponseHandler defaultPlayerMovementHandler;
  private final ZoneStateDeltaHandler defaultZoneStateDeltaHandler;
  private final GatewayErrorResponseHandler defaultGatewayErrorHandler;

  private volatile EventLoopGroup group;
  private volatile Channel datagramChannel;
  private volatile QuicChannel quicChannel;
  private volatile QuicStreamChannel streamChannel;
  @Setter private volatile Runnable disconnectListener;

  public QuicClient(
    ClientConfiguration properties,
    ClientState state,
    LoginResponseHandler loginHandler,
    CharacterListResponseHandler characterListHandler,
    CreateCharacterResponseHandler createCharacterHandler,
    PongPacketHandler pongHandler,
    SelectCharacterResponseHandler selectCharacterHandler,
    ReconnectResponseHandler reconnectHandler,
    JoinWorldResponseHandler joinWorldHandler,
    ZoneTransferNotificationHandler zoneTransferHandler,
    ZoneTransferRejectedNotificationHandler zoneTransferRejectedHandler,
    PlayerMovementResponseHandler playerMovementHandler,
    ZoneStateDeltaHandler zoneStateDeltaHandler,
    GatewayErrorResponseHandler gatewayErrorHandler) {
    this.properties = properties;
    this.state = state;
    this.router = new IndexedPacketRouter();

    this.defaultLoginHandler = loginHandler;
    this.defaultCharacterListHandler = characterListHandler;
    this.defaultCreateCharacterHandler = createCharacterHandler;
    this.defaultPongHandler = pongHandler;
    this.defaultSelectCharacterHandler = selectCharacterHandler;
    this.defaultReconnectHandler = reconnectHandler;
    this.defaultJoinWorldHandler = joinWorldHandler;
    this.defaultZoneTransferHandler = zoneTransferHandler;
    this.defaultZoneTransferRejectedHandler = zoneTransferRejectedHandler;
    this.defaultPlayerMovementHandler = playerMovementHandler;
    this.defaultZoneStateDeltaHandler = zoneStateDeltaHandler;
    this.defaultGatewayErrorHandler = gatewayErrorHandler;

    registerDefaultHandlers();
  }

  public void registerDefaultHandlers() {
    this.router.register(MessageType.LOGIN_RESPONSE, defaultLoginHandler);
    this.router.register(MessageType.CHARACTER_LIST_RESPONSE, defaultCharacterListHandler);
    this.router.register(MessageType.CREATE_CHARACTER_RESPONSE, defaultCreateCharacterHandler);
    this.router.register(MessageType.PONG, defaultPongHandler);
    this.router.register(MessageType.GATEWAY_ERROR_RESPONSE, defaultGatewayErrorHandler);
    this.router.register(MessageType.SELECT_CHARACTER_RESPONSE, defaultSelectCharacterHandler);
    this.router.register(MessageType.RECONNECT_RESPONSE, defaultReconnectHandler);
    this.router.register(MessageType.TOKEN_REFRESH_RESPONSE, (ctx, packet) -> {
      if (packet instanceof TokenRefreshResponse resp && resp.success()) {
        state.setAuthToken(resp.token());
      }
    });
    this.router.register(MessageType.JOIN_WORLD_RESPONSE, defaultJoinWorldHandler);
    this.router.register(MessageType.ZONE_TRANSFER_NOTIFICATION, defaultZoneTransferHandler);
    this.router.register(MessageType.ZONE_TRANSFER_REJECTED, defaultZoneTransferRejectedHandler);
    this.router.register(MessageType.PLAYER_MOVEMENT_RESPONSE, defaultPlayerMovementHandler);
    this.router.register(MessageType.ZONE_STATE_DELTA_BROADCAST, defaultZoneStateDeltaHandler);
  }

  public <T extends PacketMessage> QuicClient on(short messageId, PacketHandler<T> handler) {
    router.register(messageId, handler);
    return this;
  }

  public Future<Void> connect() throws Exception {
    if (group != null || datagramChannel != null || quicChannel != null || streamChannel != null) {
      close();
    }

    EventLoopGroup localGroup = new NioEventLoopGroup(1);
    this.group = localGroup;

    try {
      Channel localDatagram = bindDatagramChannel(localGroup);
      this.datagramChannel = localDatagram;

      ClientConfiguration.GatewayProperties gatewayProperties = properties.getGateway();
      int port = gatewayProperties.getPort();
      String host = gatewayProperties.getHostname();
      log.info("[CLIENT] Connecting to QUIC gateway at {}:{}...", host, port);

      Promise<Void> connectPromise = localGroup.next().newPromise();
      QuicChannel.newBootstrap(localDatagram)
        .handler(buildQuicChannelHandler())
        .remoteAddress(new InetSocketAddress(host, port))
        .connect()
        .addListener((Future<QuicChannel> future) ->
          onQuicConnected(future, localDatagram, localGroup, connectPromise));

      return connectPromise;
    } catch (Exception e) {
      close();
      throw e;
    }
  }

  private Channel bindDatagramChannel(EventLoopGroup localGroup) throws Exception {
    String trustCertPath = properties.getGateway().getTrustCertPath();
    QuicSslContextBuilder sslBuilder = QuicSslContextBuilder.forClient()
      .applicationProtocols(ProtocolConstants.ALPN_PROTOCOL);
    if (trustCertPath != null && !trustCertPath.isBlank()) {
      File certFile = new File(trustCertPath);
      if (!certFile.isFile()) {
        throw new IllegalStateException("Configured gateway trust certificate does not exist: " + trustCertPath);
      }
      sslBuilder.trustManager(certFile);
    } else {
      sslBuilder.trustManager(InsecureTrustManagerFactory.INSTANCE);
    }
    QuicSslContext sslContext = sslBuilder.build();

    ChannelHandler codec = new QuicClientCodecBuilder()
      .sslContext(sslContext)
      .maxIdleTimeout(30, TimeUnit.SECONDS)
      .initialMaxData(10000000)
      .initialMaxStreamDataBidirectionalLocal(1000000)
      .initialMaxStreamDataBidirectionalRemote(1000000)
      .build();

    return new Bootstrap()
      .group(localGroup)
      .channel(NioDatagramChannel.class)
      .handler(codec)
      .bind(0)
      .sync()
      .channel();
  }

  private ChannelInboundHandlerAdapter buildQuicChannelHandler() {
    return new ChannelInboundHandlerAdapter() {
      @Override
      public void channelInactive(ChannelHandlerContext ctx) {
        log.info("[CLIENT] QuicChannel inactive.");
        QuicStreamChannel stream = streamChannel;
        if (stream != null && stream.isActive()) {
          stream.close();
        }
        Runnable listener = disconnectListener;
        if (listener != null) {
          listener.run();
        } else {
          state.setConnectionState(ClientConnectionState.DISCONNECTED);
        }
        ctx.fireChannelInactive();
      }

      @Override
      public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("[CLIENT] Connection error: {}", cause.getMessage());
        ctx.close();
      }
    };
  }

  private void onQuicConnected(
      Future<QuicChannel> future,
      Channel localDatagram,
      EventLoopGroup localGroup,
      Promise<Void> connectPromise
  ) {
    if (!future.isSuccess()) {
      cleanupFailedConnect(null, localDatagram, localGroup);
      connectPromise.tryFailure(future.cause());
      return;
    }

    QuicChannel localQuic = future.getNow();
    this.quicChannel = localQuic;
    log.info("[CLIENT] QUIC Handshake successful. Opening bidirectional stream...");

    localQuic.createStream(QuicStreamType.BIDIRECTIONAL, buildStreamInitializer(localQuic))
      .addListener((Future<QuicStreamChannel> streamFuture) -> {
        if (streamFuture.isSuccess()) {
          this.streamChannel = streamFuture.getNow();
          log.info("[CLIENT] Bidirectional stream ready.");
          connectPromise.trySuccess(null);
        } else {
          cleanupFailedConnect(localQuic, localDatagram, localGroup);
          connectPromise.tryFailure(streamFuture.cause());
        }
      });
  }

  private ChannelInitializer<QuicStreamChannel> buildStreamInitializer(QuicChannel localQuic) {
    return new ChannelInitializer<>() {
      @Override
      protected void initChannel(QuicStreamChannel ch) {
        ch.config().setAllowHalfClosure(false);
        ch.pipeline().addLast(
          NettyFraming.newLengthFieldDecoder(),
          NettyFraming.newLengthFieldPrepender(),
          new ClientEnvelopeCodec(),
          new ClientEnvelopePayloadDecoder(),
          new ClientMessageEncoder(),
          new InboundDispatchHandler(router),
          new ChannelInboundHandlerAdapter() {
            @Override
            public void channelInactive(ChannelHandlerContext ctx) {
              if (localQuic.isActive()) {
                localQuic.close();
              }
              ctx.fireChannelInactive();
            }
          }
        );
      }
    };
  }

  private void cleanupFailedConnect(QuicChannel quic, Channel datagram, EventLoopGroup eventGroup) {
    this.streamChannel = null;
    this.quicChannel = null;
    this.datagramChannel = null;
    this.group = null;
    if (quic != null && quic.isOpen()) {
      quic.close();
    }
    if (datagram != null && datagram.isOpen()) {
      datagram.close();
    }
    if (eventGroup != null && !eventGroup.isShutdown()) {
      eventGroup.shutdownGracefully(0, 50, TimeUnit.MILLISECONDS);
    }
  }

  public ChannelFuture send(PacketMessage message) {
    QuicStreamChannel stream = this.streamChannel;
    if (stream == null || !stream.isActive()) {
      throw new IllegalStateException("Client is not connected. Call connect() first.");
    }
    return stream.writeAndFlush(message).addListener((ChannelFutureListener) future -> {
      if (!future.isSuccess()) {
        log.error("[CLIENT] Failed to send message (svc: {}, msg: {}): {}",
          message.serviceId(), message.messageId(), future.cause().getMessage(), future.cause());
      }
    });
  }

  public ChannelFuture sendRaw(ByteBuf byteBuf) {
    QuicStreamChannel stream = this.streamChannel;
    if (stream == null || !stream.isActive()) {
      byteBuf.release();
      throw new IllegalStateException("Client is not connected. Call connect() first.");
    }
    return stream.writeAndFlush(byteBuf).addListener((ChannelFutureListener) future -> {
      if (!future.isSuccess()) {
        log.error("[CLIENT] Failed to send raw frame: {}", future.cause().getMessage(), future.cause());
      }
    });
  }

  public boolean isConnected() {
    QuicStreamChannel stream = this.streamChannel;
    QuicChannel quic = this.quicChannel;
    return stream != null && stream.isActive()
      && quic != null && quic.isActive();
  }

  public ChannelFuture reconnect(String authToken) {
    return send(new ReconnectRequest(authToken));
  }

  @Override
  @PreDestroy
  public void close() {
    log.info("[CLIENT] Shutting down client...");
    QuicStreamChannel stream = this.streamChannel;
    QuicChannel quic = this.quicChannel;
    Channel datagram = this.datagramChannel;
    EventLoopGroup eventGroup = this.group;

    this.streamChannel = null;
    this.quicChannel = null;
    this.datagramChannel = null;
    this.group = null;

    closeChannel(stream);
    closeChannel(quic);
    closeChannel(datagram);

    if (eventGroup != null && !eventGroup.isShutdown()) {
      boolean inEventLoop = false;
      for (EventExecutor exec : eventGroup) {
        if (exec.inEventLoop()) {
          inEventLoop = true;
          break;
        }
      }
      Future<?> shutdownFuture = eventGroup.shutdownGracefully(0, 50, TimeUnit.MILLISECONDS);
      if (!inEventLoop) {
        shutdownFuture.syncUninterruptibly();
      }
    }
  }

  private static void closeChannel(Channel ch) {
    if (ch != null && ch.isOpen()) {
      ChannelFuture future = ch.close();
      if (!ch.eventLoop().inEventLoop()) {
        future.syncUninterruptibly();
      }
    }
  }
}
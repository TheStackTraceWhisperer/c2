package catalyst.server.gateway;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.ClientEnvelopeCodec;
import catalyst.protocol.MessageType;
import catalyst.protocol.NettyFraming;
import catalyst.protocol.ProtocolConstants;
import catalyst.server.config.GatewayProperties;
import catalyst.server.gateway.backend.BackendConnectionManager;
import catalyst.server.gateway.handler.SetSessionAuthStateHandler;
import catalyst.server.gateway.handler.SetSessionCharacterHandler;
import catalyst.server.gateway.handler.SetSessionWorldHandler;
import catalyst.server.gateway.handler.SetSessionZoneHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.GatewayNodeIdResolver;
import catalyst.server.gateway.session.SessionIdGenerator;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelope;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.incubator.codec.quic.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Context
@Requires(env = "gateway")
@RequiredArgsConstructor
public class QuicGateway {

  private final GatewayProperties properties;
  @Getter private final BackendConnectionManager connectionManager;

  private final SetSessionAuthStateHandler authStateHandler;
  private final SetSessionCharacterHandler characterHandler;
  private final SetSessionWorldHandler worldHandler;
  private final SetSessionZoneHandler zoneHandler;

  @Getter private final IndexedPacketRouter controlRouter = new IndexedPacketRouter();
  private final Set<GatewayClientSession> activeSessions = ConcurrentHashMap.newKeySet();

  private EventLoopGroup group;
  private Channel inboundDatagramChannel;
  private SessionIdGenerator sessionIdGenerator;
  private volatile int resolvedNodeId = 1;
  private volatile boolean draining;

  @PostConstruct
  public void start() throws Exception {
    controlRouter.register(MessageType.CTRL_SET_AUTH_STATE, authStateHandler);
    controlRouter.register(MessageType.CTRL_SET_CHARACTER, characterHandler);
    controlRouter.register(MessageType.CTRL_SET_WORLD, worldHandler);
    zoneHandler.setControlRouter(controlRouter);
    controlRouter.register(MessageType.CTRL_SET_ZONE, zoneHandler);
    controlRouter.register(MessageType.CTRL_ZONE_TRANSFER_REQUEST, zoneHandler::handleTransferRequest);
    controlRouter.register(MessageType.CTRL_ZONE_TRANSFER_ABORTED, zoneHandler::handleTransferAborted);

    int nodeId = GatewayNodeIdResolver.resolve(properties.getNodeId(), properties.getPodName());
    this.resolvedNodeId = nodeId;
    sessionIdGenerator = new SessionIdGenerator(nodeId);
    group = new NioEventLoopGroup(Math.max(1, properties.getEventLoopThreads()));
    group.next().submit(QuicGateway::warmupSerializers).sync();
    connectionManager.init(group);

    QuicSslContext serverSslContext = GatewayTlsContextFactory.buildServerSslContext(
        properties.getTlsCertPath(), properties.getTlsKeyPath());
    ChannelHandler serverCodec = buildServerCodec(serverSslContext);

    inboundDatagramChannel = new Bootstrap()
      .group(group)
      .channel(NioDatagramChannel.class)
      .handler(serverCodec)
      .bind(new InetSocketAddress(properties.getHost(), properties.getPort()))
      .sync()
      .channel();

    log.info("[GATEWAY] Node {} listening on UDP {}:{}", nodeId, properties.getHost(), properties.getPort());
  }

  private static void warmupSerializers() {
    var backendFory = BackendForySerializationProvider.get();
    backendFory.deserialize(backendFory.serialize(new SetSessionAuthStateControlMessage(true, 0L)));
    backendFory.deserialize(backendFory.serialize(new SetSessionZoneControlMessage(0, "", 0)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferRequestControlMessage(0, 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferAbortedControlMessage(0, 0, "warmup")));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferFailedControlMessage(0, 0, "warmup")));
    backendFory.deserialize(backendFory.serialize(new SessionDisconnectedEvent(0L, 0L)));
    var clientFory = ForySerializationProvider.get();
    clientFory.deserialize(clientFory.serialize(new GatewayErrorResponse((short) 0, (short) 0, (short) 0, "warmup")));
    clientFory.deserialize(clientFory.serialize(new ZoneTransferNotification(0, "", 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    clientFory.deserialize(clientFory.serialize(new ZoneTransferRejectedNotification(0, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "warmup")));
  }

  private ChannelHandler buildServerCodec(QuicSslContext serverSslContext) {
    return new QuicServerCodecBuilder()
      .sslContext(serverSslContext)
      .maxIdleTimeout(30, TimeUnit.SECONDS)
      .initialMaxData(10000000)
      .initialMaxStreamDataBidirectionalLocal(1000000)
      .initialMaxStreamDataBidirectionalRemote(1000000)
      .initialMaxStreamsBidirectional(4)
      .tokenHandler(InsecureQuicTokenHandler.INSTANCE)
      .handler(new ChannelInitializer<QuicChannel>() {
        @Override
        protected void initChannel(QuicChannel quicChannel) {
          long sid = sessionIdGenerator.nextSessionId();
          GatewayClientSession session = new GatewayClientSession(sid, quicChannel, properties.getRateCapacity(), properties.getRateRefill());
          quicChannel.attr(GatewayClientSession.KEY).set(session);
          activeSessions.add(session);
          log.info("[GATEWAY] Assigned GatewayClientSession #{} to QuicChannel {}", sid, quicChannel);

          quicChannel.pipeline().addLast(new ChannelInboundHandlerAdapter() {
            @Override
            public void channelInactive(ChannelHandlerContext ctx) {
              activeSessions.remove(session);
              handleSessionDisconnect(session);
              ctx.fireChannelInactive();
            }
          });
        }
      })
      .streamHandler(new ChannelInitializer<QuicStreamChannel>() {
        @Override
        protected void initChannel(QuicStreamChannel ch) {
          ch.config().setWriteBufferWaterMark(new WriteBufferWaterMark(32 * 1024, 64 * 1024));
          ch.pipeline().addLast(
            NettyFraming.newLengthFieldDecoder(),
            NettyFraming.newLengthFieldPrepender(),
            new ClientEnvelopeCodec(),
            new GatewayInboundStreamHandler(QuicGateway.this)
          );
        }
      })
      .build();
  }

  public boolean isRunning() {
    return inboundDatagramChannel != null && inboundDatagramChannel.isActive();
  }

  public boolean isReady() {
    return !draining && isRunning();
  }

  public int getNodeId() {
    return resolvedNodeId;
  }

  public int getActiveSessionCount() {
    return activeSessions.size();
  }

  private void handleSessionDisconnect(GatewayClientSession session) {
    long sessionId = session.getSessionId();
    long characterId = session.getCharacterId();
    int streamCount = session.getBackendStreams().size();

    if (streamCount == 0) return;

    log.info("[GATEWAY] Client disconnected: Session #{} (Char #{}). Broadcasting teardown...", sessionId, characterId);
    SessionDisconnectedEvent disconnectEvent = new SessionDisconnectedEvent(sessionId, System.currentTimeMillis());
    byte[] disconnectBytes = BackendForySerializationProvider.get().serialize(disconnectEvent);

    session.getBackendStreams().forEach((endpointKey, backendStream) -> {
      if (backendStream.isActive()) {
        short svcId = endpointKey.serviceId();
        ByteBuf payloadBuf = backendStream.alloc().buffer(disconnectBytes.length).writeBytes(disconnectBytes);
        BackendEnvelope envelope = new BackendEnvelope(sessionId, characterId, svcId, MessageType.SESSION_DISCONNECTED, payloadBuf);
        backendStream.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
          if (!f.isSuccess()) {
            log.warn("[GATEWAY] Failed to send disconnect event to svc {} for Session #{}: {}",
              svcId, sessionId, f.cause() != null ? f.cause().getMessage() : "unknown");
          }
          backendStream.close();
        });
      }
    });

    session.getBackendStreams().clear();
  }

  @PreDestroy
  public void stop() {
    log.info("[GATEWAY] Draining and shutting down gateway ({} active sessions)...", activeSessions.size());
    draining = true;
    for (GatewayClientSession session : activeSessions) {
      if (session.getQuicChannel() != null && session.getQuicChannel().isActive()) {
        session.getQuicChannel().close();
      }
    }
    if (inboundDatagramChannel != null) inboundDatagramChannel.close();
    if (group != null) group.shutdownGracefully();
  }
}
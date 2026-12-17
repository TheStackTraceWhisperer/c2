package catalyst.server.gateway;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.ClientEnvelopeCodec;
import catalyst.protocol.ServiceType;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.config.LoginServerProperties;
import catalyst.server.gateway.backend.BackendConnectionManager;
import catalyst.server.gateway.handler.SetSessionZoneHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.core.ServerEnvelopePayloadDecoder;
import catalyst.server.protocol.BackendEnvelopeCodec;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.EventLoop;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.util.ResourceLeakDetector;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import static catalyst.server.gateway.GatewayStreamHandlersTest.createStubConnManager;
import static org.assertj.core.api.Assertions.assertThat;

class GatewayZoneTransferHandlersTest {

  @BeforeAll
  static void enableParanoid() {
    ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
  }

  private static Object decodeClientPacket(EmbeddedChannel clientChannel) {
    ByteBuf frame = clientChannel.readOutbound();
    assertThat(frame).isNotNull();
    EmbeddedChannel decodeCh = new EmbeddedChannel(new ClientEnvelopeCodec());
    try {
      assertThat(decodeCh.writeInbound(frame)).isTrue();
      ClientEnvelope env = decodeCh.readInbound();
      assertThat(env).isNotNull();
      byte[] bytes = new byte[env.payload().readableBytes()];
      env.payload().readBytes(bytes);
      Object decoded = ForySerializationProvider.get().deserialize(bytes);
      assertThat(env.release()).isTrue();
      assertThat(frame.refCnt()).isZero();
      return decoded;
    } finally {
      decodeCh.finishAndReleaseAll();
    }
  }

  private static Object decodeBackendPacket(EmbeddedChannel backendChannel) {
    ByteBuf frame = backendChannel.readOutbound();
    assertThat(frame).isNotNull();
    EmbeddedChannel serverDecoder = new EmbeddedChannel(new BackendEnvelopeCodec(), new ServerEnvelopePayloadDecoder());
    try {
      assertThat(serverDecoder.writeInbound(frame)).isTrue();
      Object decoded = serverDecoder.readInbound();
      assertThat(decoded).isNotNull();
      assertThat(frame.refCnt()).isZero();
      return decoded;
    } finally {
      serverDecoder.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler sends zoneTransfer=true disconnect without leaking payload")
  void testSetSessionZoneHandlerZeroLeak() {
    GatewayClientSession session = new GatewayClientSession(400L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setCurrentZoneId(230);
    session.setZoneEndpoint(new EndpointTarget("127.0.0.1", 9995));

    EmbeddedChannel oldZoneEmbedded = new EmbeddedChannel(new BackendEnvelopeCodec());
    session.getBackendStreams().put(new EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995), oldZoneEmbedded);

    EmbeddedChannel ctxCh = new EmbeddedChannel();
    ctxCh.attr(GatewayClientSession.KEY).set(session);
    ctxCh.pipeline().addLast(new ChannelInboundHandlerAdapter());
    ChannelHandlerContext ctx = ctxCh.pipeline().firstContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, false));
      handler.handle(ctx, new SetSessionZoneControlMessage(231, "127.0.0.1", 9996));

      assertThat(session.getCurrentZoneId()).isEqualTo(231);
      assertThat(session.getZoneEndpoint()).isEqualTo(new EndpointTarget("127.0.0.1", 9996));

      SessionDisconnectedEvent event = (SessionDisconnectedEvent) decodeBackendPacket(oldZoneEmbedded);
      assertThat(event.sessionId()).isEqualTo(400L);
      assertThat(event.zoneTransfer()).isTrue();
    } finally {
      oldZoneEmbedded.finishAndReleaseAll();
      ctxCh.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler pre-connect failure keeps old zone active and emits Failed(World), Aborted(OldZone), Rejected(Client)")
  void testSetSessionZoneHandlerPreConnectFailureRollsBackCleanly() {
    GatewayClientSession session = seededSession(401L, 230, "127.0.0.1", 9995);
    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EndpointKey oldKey = new EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995);
    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    session.getBackendStreams().put(oldKey, oldZoneChannel);

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    worldChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext worldCtx = worldChannel.pipeline().lastContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, true));
      handler.handle(worldCtx, new SetSessionZoneControlMessage(230, 232, "10.0.0.232", 9232, 1f, 2f, 3f, 90f, 0f, 1000, true));
      worldChannel.runPendingTasks();

      assertThat(session.getCurrentZoneId()).isEqualTo(230);
      assertThat(session.getZoneEndpoint()).isEqualTo(new EndpointTarget("127.0.0.1", 9995));
      assertThat(session.getBackendStreams().get(oldKey)).isSameAs(oldZoneChannel);
      assertThat(oldZoneChannel.isActive()).isTrue();

      ZoneTransferFailedControlMessage failed = (ZoneTransferFailedControlMessage) decodeBackendPacket(worldChannel);
      assertThat(failed.sourceZoneId()).isEqualTo(230);
      assertThat(failed.targetZoneId()).isEqualTo(232);

      ZoneTransferAbortedControlMessage aborted = (ZoneTransferAbortedControlMessage) decodeBackendPacket(oldZoneChannel);
      assertThat(aborted.sourceZoneId()).isEqualTo(230);
      assertThat(aborted.targetZoneId()).isEqualTo(232);

      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) decodeClientPacket(clientChannel);
      assertThat(rejected.targetZoneId()).isEqualTo(232);
      assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.TARGET_ZONE_UNREACHABLE);
    } finally {
      worldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler pre-connect success swaps routing, disconnects old zone, and sends ZoneTransferNotification directly to client")
  void testSetSessionZoneHandlerPreConnectSuccessAndSameEndpointGuard() {
    AtomicReference<Promise<QuicChannel>> connectPromise = new AtomicReference<>();
    GatewayClientSession session = seededSession(402L, 230, "127.0.0.1", 9995);
    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EndpointKey oldKey = new EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995);
    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    session.getBackendStreams().put(oldKey, oldZoneChannel);

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    worldChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext worldCtx = worldChannel.pipeline().lastContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(connectPromise, false));
      verifySameEndpointGuard(handler, worldCtx, session, oldKey, oldZoneChannel, clientChannel);
      verifyCrossPodSwap(handler, worldCtx, worldChannel, session, oldKey, oldZoneChannel, clientChannel, connectPromise);
      verifyConcurrentSwapDoesNotClobberNewStream(handler, worldCtx, worldChannel, session, clientChannel, connectPromise);
    } finally {
      worldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  private static void verifySameEndpointGuard(
      SetSessionZoneHandler handler, ChannelHandlerContext worldCtx, GatewayClientSession session,
      EndpointKey oldKey, EmbeddedChannel oldZoneChannel, EmbeddedChannel clientChannel) {
    handler.handle(worldCtx, new SetSessionZoneControlMessage(230, 230, "127.0.0.1", 9995, 5f, -2f, 6f, 45f, 0f, 800, true));
    assertThat(oldZoneChannel.isActive()).isTrue();
    assertThat(session.getBackendStreams().get(oldKey)).isSameAs(oldZoneChannel);
    ZoneTransferNotification sameEpNotif = (ZoneTransferNotification) decodeClientPacket(clientChannel);
    assertThat(sameEpNotif.targetZoneId()).isEqualTo(230);
    assertThat(sameEpNotif.spawnYaw()).isEqualTo(45f);
  }

  private static void verifyCrossPodSwap(
      SetSessionZoneHandler handler, ChannelHandlerContext worldCtx, EmbeddedChannel worldChannel,
      GatewayClientSession session, EndpointKey oldKey, EmbeddedChannel oldZoneChannel, EmbeddedChannel clientChannel,
      AtomicReference<Promise<QuicChannel>> connectPromise) {
    handler.handle(worldCtx, new SetSessionZoneControlMessage(230, 231, "10.0.0.231", 9231, 0.13f, 0.0f, -28.64f, 1.8f, 0.0f, 1000, true));
    assertThat(session.getCurrentZoneId()).isEqualTo(230);
    assertThat(oldZoneChannel.isActive()).isTrue();

    connectPromise.get().setSuccess(null);
    worldChannel.runPendingTasks();

    assertThat(session.getCurrentZoneId()).isEqualTo(231);
    assertThat(session.getZoneEndpoint()).isEqualTo(new EndpointTarget("10.0.0.231", 9231));
    assertThat(session.getBackendStreams().containsKey(oldKey)).isFalse();

    SessionDisconnectedEvent disc = (SessionDisconnectedEvent) decodeBackendPacket(oldZoneChannel);
    assertThat(disc.zoneTransfer()).isTrue();

    ZoneTransferNotification notif = (ZoneTransferNotification) decodeClientPacket(clientChannel);
    assertThat(notif.targetZoneId()).isEqualTo(231);
    assertThat(notif.zoneHost()).isEqualTo("10.0.0.231");
    assertThat(notif.zonePort()).isEqualTo(9231);
    assertThat(notif.spawnX()).isEqualTo(0.13f);
    assertThat(notif.spawnZ()).isEqualTo(-28.64f);
    assertThat(notif.spawnYaw()).isEqualTo(1.8f);
  }

  private static void verifyConcurrentSwapDoesNotClobberNewStream(
      SetSessionZoneHandler handler, ChannelHandlerContext worldCtx, EmbeddedChannel worldChannel,
      GatewayClientSession session, EmbeddedChannel clientChannel, AtomicReference<Promise<QuicChannel>> connectPromise) {
    EmbeddedChannel newZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    EndpointKey newKey = new EndpointKey(ServiceType.ZONE, "10.0.0.235", 9235);
    try {
      handler.handle(worldCtx, new SetSessionZoneControlMessage(231, 235, "10.0.0.235", 9235, 10f, 0f, 20f, 0f, 0f, 1000, true));
      session.swapZone(235, new EndpointTarget("10.0.0.235", 9235));
      session.getBackendStreams().put(newKey, newZoneChannel);

      connectPromise.get().setSuccess(null);
      worldChannel.runPendingTasks();

      assertThat(newZoneChannel.isActive()).isTrue();
      assertThat(session.getBackendStreams().get(newKey)).isSameAs(newZoneChannel);
      assertThat((Object) newZoneChannel.readOutbound()).isNull();
      ZoneTransferNotification notif235 = (ZoneTransferNotification) decodeClientPacket(clientChannel);
      assertThat(notif235.targetZoneId()).isEqualTo(235);
    } finally {
      newZoneChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler.handleTransferRequest forwards to active WORLD stream and aborts cleanly if WORLD stream is missing")
  void testTransferRequestForwardingAndMissingWorldAbort() {
    GatewayClientSession session = new GatewayClientSession(403L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();
    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, true));
      ZoneTransferRequestControlMessage req = new ZoneTransferRequestControlMessage(230, 231, 1f, 2f, 3f, 90f, 0f, 1000);

      handler.handleTransferRequest(oldZoneCtx, req);
      oldZoneChannel.runPendingTasks();
      ZoneTransferAbortedControlMessage aborted = (ZoneTransferAbortedControlMessage) decodeBackendPacket(oldZoneChannel);
      assertThat(aborted.sourceZoneId()).isEqualTo(230);
      assertThat(aborted.targetZoneId()).isEqualTo(231);
      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) decodeClientPacket(clientChannel);
      assertThat(rejected.targetZoneId()).isEqualTo(231);
      assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);

      session.getBackendStreams().put(new EndpointKey(ServiceType.WORLD, "127.0.0.1", 9996), worldChannel);
      handler.handleTransferRequest(oldZoneCtx, req);
      assertThat(decodeBackendPacket(worldChannel)).isEqualTo(req);
    } finally {
      worldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler.handleTransferRequest lazily re-opens WORLD stream when missing or inactive")
  void testTransferRequestLazyWorldReconnect() {
    GatewayClientSession session = new GatewayClientSession(404L, null, 100, 100);
    session.setCharacterId(1002L);
    session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    EmbeddedChannel staleWorldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    staleWorldChannel.close();
    EndpointKey worldKey = new EndpointKey(ServiceType.WORLD, "127.0.0.1", 9996);
    session.getBackendStreams().put(worldKey, staleWorldChannel);

    EmbeddedChannel reconnectedWorldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    QuicStreamChannel streamProxy = createStreamProxy(reconnectedWorldChannel);
    BackendConnectionManager reconnectConnMgr = createReconnectConnMgr(reconnectedWorldChannel, streamProxy);

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(reconnectConnMgr);
      handler.setControlRouter(new IndexedPacketRouter());
      ZoneTransferRequestControlMessage req = new ZoneTransferRequestControlMessage(230, 231, 1f, 2f, 3f, 90f, 0f, 1000);

      handler.handleTransferRequest(oldZoneCtx, req);
      oldZoneChannel.runPendingTasks();
      reconnectedWorldChannel.runPendingTasks();

      assertThat(session.getBackendStreams().get(worldKey)).isSameAs(streamProxy);
      assertThat((Object) oldZoneChannel.readOutbound()).isNull();
      assertThat((Object) clientChannel.readOutbound()).isNull();
      assertThat(decodeBackendPacket(reconnectedWorldChannel)).isEqualTo(req);
    } finally {
      reconnectedWorldChannel.finishAndReleaseAll();
      staleWorldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  private static GatewayClientSession seededSession(long sessionId, int zoneId, String host, int port) {
    GatewayClientSession session = new GatewayClientSession(sessionId, null, 100, 100);
    session.setCharacterId(1001L);
    session.setCurrentZoneId(zoneId);
    session.setZoneEndpoint(new EndpointTarget(host, port));
    return session;
  }

  private static QuicStreamChannel createStreamProxy(EmbeddedChannel delegate) {
    return (QuicStreamChannel) Proxy.newProxyInstance(
      QuicStreamChannel.class.getClassLoader(),
      new Class<?>[]{QuicStreamChannel.class},
      (proxy, method, args) -> {
        Method target = delegate.getClass().getMethod(method.getName(), method.getParameterTypes());
        return target.invoke(delegate, args);
      }
    );
  }

  private static BackendConnectionManager createReconnectConnMgr(
      EmbeddedChannel delegate, QuicStreamChannel streamProxy) {
    QuicChannel quicChannelProxy = (QuicChannel) Proxy.newProxyInstance(
      QuicChannel.class.getClassLoader(),
      new Class<?>[]{QuicChannel.class},
      (proxy, method, args) -> {
        if ("createStream".equals(method.getName()) && args != null && args.length >= 2) {
          Promise<QuicStreamChannel> streamPromise = delegate.eventLoop().newPromise();
          streamPromise.setSuccess(streamProxy);
          return streamPromise;
        }
        throw new UnsupportedOperationException("Unexpected QuicChannel call: " + method.getName());
      }
    );
    return new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties()) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        Promise<QuicChannel> p = eventLoop.newPromise();
        p.setSuccess(quicChannelProxy);
        return p;
      }
    };
  }
}

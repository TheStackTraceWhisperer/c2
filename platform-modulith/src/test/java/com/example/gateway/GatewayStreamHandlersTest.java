package com.example.gateway;

import com.example.common.dto.GatewayErrorResponse;
import com.example.common.codec.ForySerializationProvider;
import com.example.common.dto.PingMessage;
import com.example.common.handler.IndexedPacketRouter;
import com.example.common.protocol.*;
import com.example.config.GatewayProperties;
import com.example.config.LobbyServerProperties;
import com.example.config.LoginServerProperties;
import com.example.gateway.handler.*;
import com.example.gateway.session.ClientSession;
import com.example.server.ServerEnvelopePayloadDecoder;
import com.example.server.codec.BackendForySerializationProvider;
import com.example.server.protocol.*;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.dto.ZoneTransferRejectedNotification;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.incubator.codec.quic.QuicStreamType;
import io.netty.util.ResourceLeakDetector;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayStreamHandlersTest {

  @BeforeAll
  static void enableParanoid() {
    ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
  }

  private static QuicGateway createGateway(BackendConnectionManager connMgr) {
    return new QuicGateway(
      new GatewayProperties(),
      connMgr,
      new SetSessionAuthStateHandler(),
      new SetSessionCharacterHandler(),
      new SetSessionWorldHandler(),
      new SetSessionZoneHandler(connMgr)
    );
  }

  private static BackendConnectionManager createStubConnManager(AtomicReference<Promise<QuicChannel>> nextPromiseRef, boolean failImmediately) {
    LoginServerProperties loginProps = new LoginServerProperties();
    loginProps.setHost("127.0.0.1");
    loginProps.setPort(9991);
    LobbyServerProperties lobbyProps = new LobbyServerProperties();
    lobbyProps.setHost("127.0.0.1");
    lobbyProps.setPort(9992);

    return new BackendConnectionManager(loginProps, lobbyProps) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        Promise<QuicChannel> p = eventLoop.newPromise();
        if (nextPromiseRef != null) {
          nextPromiseRef.set(p);
        }
        if (failImmediately) {
          p.setFailure(new IllegalStateException("Simulated backend offline"));
        }
        return p;
      }
    };
  }

  private static GatewayErrorResponse decodeOutboundError(EmbeddedChannel clientChannel) {
    ByteBuf frame = clientChannel.readOutbound();
    assertThat(frame).isNotNull();
    EmbeddedChannel decodeCh = new EmbeddedChannel(new ClientEnvelopeCodec());
    try {
      assertThat(decodeCh.writeInbound(frame)).isTrue();
      ClientEnvelope env = decodeCh.readInbound();
      assertThat(env).isNotNull();
      assertThat(env.messageId()).isEqualTo(MessageType.GATEWAY_ERROR_RESPONSE);
      byte[] bytes = new byte[env.payload().readableBytes()];
      env.payload().readBytes(bytes);
      GatewayErrorResponse err = (GatewayErrorResponse) ForySerializationProvider.get().deserialize(bytes);
      assertThat(err).isNotNull();
      assertThat(env.release()).isTrue();
      assertThat(frame.refCnt()).isZero();
      return err;
    } finally {
      decodeCh.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("GatewayInboundStreamHandler rejects spoofed GATEWAY/reserved/SESSION_DISCONNECTED frames without leaking")
  void testSpoofingRejectionZeroLeak() {
    short[][] spoofedPairs = {
      {ServiceType.GATEWAY, MessageType.CTRL_SET_AUTH_STATE},
      {ServiceType.AUTH, (short) 49},
      {ServiceType.AUTH, MessageType.SESSION_DISCONNECTED}
    };

    for (short[] pair : spoofedPairs) {
      QuicGateway gw = createGateway(createStubConnManager(null, false));
      EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
      ClientSession session = new ClientSession(100L, null, 100, 100);
      session.setAuthenticated(true);
      session.setCharacterId(55L);
      clientChannel.attr(ClientSession.KEY).set(session);

      ByteBuf payload = clientChannel.alloc().buffer(4).writeInt(42);
      ClientEnvelope spoofed = new ClientEnvelope(pair[0], pair[1], payload);

      try {
        assertThat(clientChannel.writeInbound(spoofed)).isFalse();
        assertThat(payload.refCnt()).isZero();

        GatewayErrorResponse err = decodeOutboundError(clientChannel);
        assertThat(err.errorCode()).isEqualTo(GatewayErrorResponse.ERROR_MALFORMED_PAYLOAD);
        assertThat(clientChannel.isOpen()).isFalse();
      } finally {
        clientChannel.finishAndReleaseAll();
      }
    }
  }

  @Test
  @DisplayName("GatewayInboundStreamHandler enforces bounded pending queue (128) and releases all buffers on overflow & close")
  void testBoundedPendingQueueAndDrainZeroLeak() {
    AtomicReference<Promise<QuicChannel>> pendingPromise = new AtomicReference<>();
    QuicGateway gw = createGateway(createStubConnManager(pendingPromise, false));
    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
    ClientSession session = new ClientSession(101L, null, 500, 500);
    clientChannel.attr(ClientSession.KEY).set(session);

    final int maxPendingEnvelopes = 128;
    List<ByteBuf> payloads = new ArrayList<>();
    try {
      for (int i = 0; i < maxPendingEnvelopes; i++) {
        ByteBuf p = clientChannel.alloc().buffer(4).writeInt(i);
        payloads.add(p);
        assertThat(clientChannel.writeInbound(new ClientEnvelope(ServiceType.AUTH, MessageType.PING, p))).isFalse();
        assertThat(p.refCnt()).isEqualTo(1); // held in pending queue
      }

      // 129th envelope must overflow, release excess payload, and emit ERROR_RATE_LIMITED
      ByteBuf overflowPayload = clientChannel.alloc().buffer(4).writeInt(999);
      assertThat(clientChannel.writeInbound(new ClientEnvelope(ServiceType.AUTH, MessageType.PING, overflowPayload))).isFalse();
      assertThat(overflowPayload.refCnt()).isZero();

      GatewayErrorResponse err = decodeOutboundError(clientChannel);
      assertThat(err.errorCode()).isEqualTo(GatewayErrorResponse.ERROR_RATE_LIMITED);

      // Closing channel drains & releases all 128 pending envelopes
      clientChannel.close().syncUninterruptibly();
      for (ByteBuf p : payloads) {
        assertThat(p.refCnt()).isZero();
      }
    } finally {
      clientChannel.finishAndReleaseAll();
    }
  }


  @Test
  @DisplayName("GatewayInboundStreamHandler sends ERROR_SERVICE_UNAVAILABLE and releases queued frames on connect failure")
  void testConnectFailureEmitsServiceUnavailableAndReleases() {
    QuicGateway gw = createGateway(createStubConnManager(null, true));
    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
    ClientSession session = new ClientSession(102L, null, 100, 100);
    clientChannel.attr(ClientSession.KEY).set(session);

    ByteBuf payload = clientChannel.alloc().buffer(4).writeInt(7);
    try {
      clientChannel.writeInbound(new ClientEnvelope(ServiceType.AUTH, MessageType.PING, payload));
      clientChannel.runPendingTasks();

      assertThat(payload.refCnt()).isZero();
      GatewayErrorResponse err = decodeOutboundError(clientChannel);
      assertThat(err.errorCode()).isEqualTo(GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE);
      assertThat(err.rejectedServiceId()).isEqualTo(ServiceType.AUTH);
      assertThat(err.rejectedMessageId()).isEqualTo(MessageType.PING);
    } finally {
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("GatewayBackendRelayHandler relays without leaks across success, inactive client, write failure, and control routing")
  void testGatewayBackendRelayHandlerZeroLeak() {
    ClientSession session = new ClientSession(200L, null, 100, 100);
    IndexedPacketRouter controlRouter = new IndexedPacketRouter();
    AtomicBoolean controlHandled = new AtomicBoolean(false);
    controlRouter.register(MessageType.CTRL_SET_AUTH_STATE, (ctx, msg) -> controlHandled.set(true));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    EmbeddedChannel backendChannel = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, controlRouter));

    try {
      // 1. Control frame consumed internally without leaking
      byte[] ctrlBytes = BackendForySerializationProvider.get().serialize(new SetSessionAuthStateControlMessage(true, 55L));
      ByteBuf ctrlBuf = backendChannel.alloc().buffer(ctrlBytes.length).writeBytes(ctrlBytes);
      assertThat(backendChannel.writeInbound(
        new BackendEnvelope(200L, 0L, ServiceType.GATEWAY, MessageType.CTRL_SET_AUTH_STATE, ctrlBuf)
      )).isFalse();
      assertThat(controlHandled.get()).isTrue();
      assertThat(ctrlBuf.refCnt()).isZero();

      // 2. Normal pass-through relay decoded with production ClientEnvelopeCodec
      ByteBuf relayBuf = backendChannel.alloc().buffer(5).writeBytes("hello".getBytes(StandardCharsets.UTF_8));
      assertThat(backendChannel.writeInbound(
        new BackendEnvelope(200L, 1001L, ServiceType.ZONE, MessageType.ZONE_STATE_DELTA_BROADCAST, relayBuf)
      )).isFalse();
      assertThat(relayBuf.refCnt()).isZero();

      ByteBuf relayedOut = clientChannel.readOutbound();
      assertThat(relayedOut).isNotNull();
      EmbeddedChannel clientDecoder = new EmbeddedChannel(new ClientEnvelopeCodec());
      try {
        assertThat(clientDecoder.writeInbound(relayedOut)).isTrue();
        ClientEnvelope decodedEnvelope = clientDecoder.readInbound();
        assertThat(decodedEnvelope).isNotNull();
        assertThat(decodedEnvelope.serviceId()).isEqualTo(ServiceType.ZONE);
        assertThat(decodedEnvelope.messageId()).isEqualTo(MessageType.ZONE_STATE_DELTA_BROADCAST);
        assertThat(decodedEnvelope.payload().toString(StandardCharsets.UTF_8)).isEqualTo("hello");
        decodedEnvelope.release();
        assertThat(relayedOut.refCnt()).isZero();
      } finally {
        clientDecoder.finishAndReleaseAll();
      }

      // 3. Downstream write failure before ClientEnvelopeCodec (no double release)
      EmbeddedChannel failingClient = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
          io.netty.util.ReferenceCountUtil.release(msg);
          promise.setFailure(new RuntimeException("Simulated write failure"));
        }
      });
      EmbeddedChannel backendForFailing = new EmbeddedChannel(new GatewayBackendRelayHandler(failingClient, session, controlRouter));
      ByteBuf failBuf = backendForFailing.alloc().buffer(4).writeInt(123);
      assertThat(backendForFailing.writeInbound(
        new BackendEnvelope(200L, 1001L, ServiceType.AUTH, MessageType.PONG, failBuf)
      )).isFalse();
      assertThat(failBuf.refCnt()).isZero();
      failingClient.finishAndReleaseAll();
      backendForFailing.finishAndReleaseAll();

      // 4. Inactive client channel drops cleanly without leak
      clientChannel.close().syncUninterruptibly();
      ByteBuf droppedBuf = backendChannel.alloc().buffer(4).writeInt(456);
      assertThat(backendChannel.writeInbound(
        new BackendEnvelope(200L, 1001L, ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_RESPONSE, droppedBuf)
      )).isFalse();
      assertThat(droppedBuf.refCnt()).isZero();
    } finally {
      backendChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("channelWritabilityChanged recovers clientStream autoRead only when all active backend streams are writable")
  void testChannelWritabilityRecoveryNoDeadlock() {
    QuicGateway gw = createGateway(createStubConnManager(null, false));
    ClientSession session = new ClientSession(300L, null, 100, 100);

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
    clientChannel.attr(ClientSession.KEY).set(session);

    EmbeddedChannel backendEmb1 = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, gw.getControlRouter()));
    EmbeddedChannel backendEmb2 = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, gw.getControlRouter()));
    backendEmb1.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));
    backendEmb2.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));
    clientChannel.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));

    session.getBackendStreams().put(new BackendConnectionManager.EndpointKey(ServiceType.AUTH, "127.0.0.1", 9991), backendEmb1);
    session.getBackendStreams().put(new BackendConnectionManager.EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995), backendEmb2);

    try {
      // Simulate both backend1 unwritable and clientChannel unwritable (the deadlock scenario)
      clientChannel.config().setAutoRead(false);
      ByteBuf big1 = Unpooled.wrappedBuffer(new byte[32]);
      backendEmb1.write(big1); // exceeds high watermark 16 -> backend1 is unwritable
      assertThat(backendEmb1.isWritable()).isFalse();

      // Now backend2 triggers writability event while backend1 is STILL unwritable -> client autoRead MUST stay false
      backendEmb2.pipeline().fireChannelWritabilityChanged();
      assertThat(clientChannel.config().isAutoRead()).isFalse();

      // Drain backend1 so all active backend streams are writable again -> client autoRead MUST recover to true
      backendEmb1.flush();
      ByteBuf drained = backendEmb1.readOutbound();
      if (drained != null) drained.release();
      assertThat(backendEmb1.isWritable()).isTrue();
      assertThat(clientChannel.config().isAutoRead()).isTrue();

      // Also test GatewayInboundStreamHandler.channelWritabilityChanged recovery path
      clientChannel.config().setAutoRead(false);
      clientChannel.pipeline().fireChannelWritabilityChanged();
      assertThat(clientChannel.config().isAutoRead()).isTrue();
    } finally {
      backendEmb1.finishAndReleaseAll();
      backendEmb2.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler sends zoneTransfer=true disconnect without leaking payload")
  void testSetSessionZoneHandlerZeroLeak() {
    ClientSession session = new ClientSession(400L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setCurrentZoneId(230);
    session.setZoneEndpoint(new EndpointTarget("127.0.0.1", 9995));

    EmbeddedChannel oldZoneEmbedded = new EmbeddedChannel(new BackendEnvelopeCodec());
    session.getBackendStreams().put(
      new BackendConnectionManager.EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995),
      oldZoneEmbedded
    );

    EmbeddedChannel ctxCh = new EmbeddedChannel();
    ctxCh.attr(ClientSession.KEY).set(session);
    ctxCh.pipeline().addLast(new ChannelInboundHandlerAdapter());
    ChannelHandlerContext ctx = ctxCh.pipeline().firstContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, false));
      handler.handle(ctx, new SetSessionZoneControlMessage(231, "127.0.0.1", 9996));

      assertThat(session.getCurrentZoneId()).isEqualTo(231);
      assertThat(session.getZoneEndpoint()).isEqualTo(new EndpointTarget("127.0.0.1", 9996));

      ByteBuf frame = oldZoneEmbedded.readOutbound();
      assertThat(frame).isNotNull();
      EmbeddedChannel serverDecoder = new EmbeddedChannel(new BackendEnvelopeCodec(), new ServerEnvelopePayloadDecoder());
      try {
        assertThat(serverDecoder.writeInbound(frame)).isTrue();
        SessionDisconnectedEvent event = serverDecoder.readInbound();
        assertThat(event).isNotNull();
        assertThat(event.sessionId()).isEqualTo(400L);
        assertThat(event.zoneTransfer()).isTrue();
        assertThat(frame.refCnt()).isZero();
      } finally {
        serverDecoder.finishAndReleaseAll();
      }
    } finally {
      oldZoneEmbedded.finishAndReleaseAll();
      ctxCh.finishAndReleaseAll();
    }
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
  @DisplayName("SetSessionZoneHandler pre-connect failure keeps old zone active and emits Failed(World), Aborted(OldZone), Rejected(Client)")
  void testSetSessionZoneHandlerPreConnectFailureRollsBackCleanly() {
    ClientSession session = new ClientSession(401L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setCurrentZoneId(230);
    session.setZoneEndpoint(new EndpointTarget("127.0.0.1", 9995));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    BackendConnectionManager.EndpointKey oldKey =
      new BackendConnectionManager.EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995);
    session.getBackendStreams().put(oldKey, oldZoneChannel);

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    worldChannel.attr(ClientSession.KEY).set(session);
    ChannelHandlerContext worldCtx = worldChannel.pipeline().lastContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, true));
      handler.handle(worldCtx, new SetSessionZoneControlMessage(
        230, 232, "10.0.0.232", 9232, 1f, 2f, 3f, 90f, 0f, 1000, true
      ));
      worldChannel.runPendingTasks();

      // Old zone stream & session routing MUST remain untouched!
      assertThat(session.getCurrentZoneId()).isEqualTo(230);
      assertThat(session.getZoneEndpoint()).isEqualTo(new EndpointTarget("127.0.0.1", 9995));
      assertThat(session.getBackendStreams().get(oldKey)).isSameAs(oldZoneChannel);
      assertThat(oldZoneChannel.isActive()).isTrue();

      // World receives ZoneTransferFailedControlMessage
      Object worldOut = decodeBackendPacket(worldChannel);
      assertThat(worldOut).isInstanceOf(ZoneTransferFailedControlMessage.class);
      ZoneTransferFailedControlMessage failed = (ZoneTransferFailedControlMessage) worldOut;
      assertThat(failed.sourceZoneId()).isEqualTo(230);
      assertThat(failed.targetZoneId()).isEqualTo(232);

      // Old Zone receives ZoneTransferAbortedControlMessage
      Object oldZoneOut = decodeBackendPacket(oldZoneChannel);
      assertThat(oldZoneOut).isInstanceOf(ZoneTransferAbortedControlMessage.class);
      ZoneTransferAbortedControlMessage aborted = (ZoneTransferAbortedControlMessage) oldZoneOut;
      assertThat(aborted.sourceZoneId()).isEqualTo(230);
      assertThat(aborted.targetZoneId()).isEqualTo(232);

      // Client receives non-fatal ZoneTransferRejectedNotification
      Object clientOut = decodeClientPacket(clientChannel);
      assertThat(clientOut).isInstanceOf(ZoneTransferRejectedNotification.class);
      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) clientOut;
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
    ClientSession session = new ClientSession(402L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setCurrentZoneId(230);
    session.setZoneEndpoint(new EndpointTarget("127.0.0.1", 9995));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    BackendConnectionManager.EndpointKey oldKey =
      new BackendConnectionManager.EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995);
    session.getBackendStreams().put(oldKey, oldZoneChannel);

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    worldChannel.attr(ClientSession.KEY).set(session);
    ChannelHandlerContext worldCtx = worldChannel.pipeline().lastContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(connectPromise, false));

      // 1. Same-endpoint guard keeps oldZoneChannel active and sends ZoneTransferNotification
      handler.handle(worldCtx, new SetSessionZoneControlMessage(
        230, 230, "127.0.0.1", 9995, 5f, -2f, 6f, 45f, 0f, 800, true
      ));
      assertThat(oldZoneChannel.isActive()).isTrue();
      assertThat(session.getBackendStreams().get(oldKey)).isSameAs(oldZoneChannel);
      ZoneTransferNotification sameEpNotif = (ZoneTransferNotification) decodeClientPacket(clientChannel);
      assertThat(sameEpNotif.targetZoneId()).isEqualTo(230);
      assertThat(sameEpNotif.spawnYaw()).isEqualTo(45f);

      // 2. Cross-pod transfer waits for pre-connect before swapping or closing oldZoneChannel
      handler.handle(worldCtx, new SetSessionZoneControlMessage(
        230, 231, "10.0.0.231", 9231, 0.13f, 0.0f, -28.64f, 1.8f, 0.0f, 1000, true
      ));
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

      // 3. Concurrent swap race: if session already moved to newEndpoint before connFuture completes, do NOT tear down newZoneChannel
      EmbeddedChannel newZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
      BackendConnectionManager.EndpointKey newKey =
        new BackendConnectionManager.EndpointKey(ServiceType.ZONE, "10.0.0.235", 9235);
      try {
        handler.handle(worldCtx, new SetSessionZoneControlMessage(
          231, 235, "10.0.0.235", 9235, 10f, 0f, 20f, 0f, 0f, 1000, true
        ));
        // Simulate concurrent transfer having already installed 10.0.0.235:9235 stream before connFuture completes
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
    } finally {
      worldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler.handleTransferRequest forwards to active WORLD stream and aborts cleanly if WORLD stream is missing")
  void testTransferRequestForwardingAndMissingWorldAbort() {
    ClientSession session = new ClientSession(403L, null, 100, 100);
    session.setCharacterId(1001L);
    session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(ClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(createStubConnManager(null, true));
      ZoneTransferRequestControlMessage req = new ZoneTransferRequestControlMessage(230, 231, 1f, 2f, 3f, 90f, 0f, 1000);

      // 1. Missing WORLD stream + reconnect failure -> aborts back to Old Zone & rejects Client
      handler.handleTransferRequest(oldZoneCtx, req);
      oldZoneChannel.runPendingTasks();
      ZoneTransferAbortedControlMessage aborted = (ZoneTransferAbortedControlMessage) decodeBackendPacket(oldZoneChannel);
      assertThat(aborted.sourceZoneId()).isEqualTo(230);
      assertThat(aborted.targetZoneId()).isEqualTo(231);
      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) decodeClientPacket(clientChannel);
      assertThat(rejected.targetZoneId()).isEqualTo(231);
      assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);

      // 2. Active WORLD stream -> forwards ZoneTransferRequestControlMessage to WORLD
      session.getBackendStreams().put(
        new BackendConnectionManager.EndpointKey(ServiceType.WORLD, "127.0.0.1", 9996),
        worldChannel
      );
      handler.handleTransferRequest(oldZoneCtx, req);
      ZoneTransferRequestControlMessage forwarded = (ZoneTransferRequestControlMessage) decodeBackendPacket(worldChannel);
      assertThat(forwarded).isEqualTo(req);
    } finally {
      worldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("SetSessionZoneHandler.handleTransferRequest lazily re-opens WORLD stream when missing or inactive")
  void testTransferRequestLazyWorldReconnect() {
    ClientSession session = new ClientSession(404L, null, 100, 100);
    session.setCharacterId(1002L);
    session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(ClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    // Seed an inactive stale WORLD stream to ensure it gets replaced
    EmbeddedChannel staleWorldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    staleWorldChannel.close();
    BackendConnectionManager.EndpointKey worldKey =
      new BackendConnectionManager.EndpointKey(ServiceType.WORLD, "127.0.0.1", 9996);
    session.getBackendStreams().put(worldKey, staleWorldChannel);

    EmbeddedChannel reconnectedWorldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    QuicStreamChannel streamProxy = (QuicStreamChannel) Proxy.newProxyInstance(
      QuicStreamChannel.class.getClassLoader(),
      new Class<?>[]{QuicStreamChannel.class},
      (proxy, method, args) -> {
        Method target = reconnectedWorldChannel.getClass().getMethod(method.getName(), method.getParameterTypes());
        return target.invoke(reconnectedWorldChannel, args);
      }
    );
    QuicChannel quicChannelProxy = (QuicChannel) Proxy.newProxyInstance(
      QuicChannel.class.getClassLoader(),
      new Class<?>[]{QuicChannel.class},
      (proxy, method, args) -> {
        if ("createStream".equals(method.getName()) && args != null && args.length >= 2) {
          Promise<QuicStreamChannel> streamPromise = reconnectedWorldChannel.eventLoop().newPromise();
          streamPromise.setSuccess(streamProxy);
          return streamPromise;
        }
        throw new UnsupportedOperationException("Unexpected QuicChannel call: " + method.getName());
      }
    );

    LoginServerProperties loginProps = new LoginServerProperties();
    LobbyServerProperties lobbyProps = new LobbyServerProperties();
    BackendConnectionManager reconnectConnMgr = new BackendConnectionManager(loginProps, lobbyProps) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        Promise<QuicChannel> p = eventLoop.newPromise();
        p.setSuccess(quicChannelProxy);
        return p;
      }
    };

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

      ZoneTransferRequestControlMessage forwarded = (ZoneTransferRequestControlMessage) decodeBackendPacket(reconnectedWorldChannel);
      assertThat(forwarded).isEqualTo(req);
    } finally {
      reconnectedWorldChannel.finishAndReleaseAll();
      staleWorldChannel.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }
}

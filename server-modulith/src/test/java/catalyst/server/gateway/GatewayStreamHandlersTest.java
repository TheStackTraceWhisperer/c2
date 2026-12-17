package catalyst.server.gateway;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.ClientEnvelopeCodec;
import catalyst.protocol.MessageType;
import catalyst.protocol.ServiceType;
import catalyst.server.config.GatewayProperties;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.config.LoginServerProperties;
import catalyst.server.gateway.backend.BackendConnectionManager;
import catalyst.server.gateway.backend.GatewayBackendRelayHandler;
import catalyst.server.gateway.handler.SetSessionAuthStateHandler;
import catalyst.server.gateway.handler.SetSessionCharacterHandler;
import catalyst.server.gateway.handler.SetSessionWorldHandler;
import catalyst.server.gateway.handler.SetSessionZoneHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelope;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.EventLoop;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.util.ReferenceCountUtil;
import io.netty.util.ResourceLeakDetector;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

  static QuicGateway createGateway(BackendConnectionManager connMgr) {
    return new QuicGateway(
      new GatewayProperties(),
      connMgr,
      new SetSessionAuthStateHandler(),
      new SetSessionCharacterHandler(),
      new SetSessionWorldHandler(),
      new SetSessionZoneHandler(connMgr)
    );
  }

  static BackendConnectionManager createStubConnManager(
      AtomicReference<Promise<QuicChannel>> nextPromiseRef, boolean failImmediately) {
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
      GatewayClientSession session = new GatewayClientSession(100L, null, 100, 100);
      session.setAuthenticated(true);
      session.setCharacterId(55L);
      clientChannel.attr(GatewayClientSession.KEY).set(session);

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
    GatewayClientSession session = new GatewayClientSession(101L, null, 500, 500);
    clientChannel.attr(GatewayClientSession.KEY).set(session);

    final int maxPendingEnvelopes = 128;
    List<ByteBuf> payloads = new ArrayList<>();
    try {
      for (int i = 0; i < maxPendingEnvelopes; i++) {
        ByteBuf p = clientChannel.alloc().buffer(4).writeInt(i);
        payloads.add(p);
        assertThat(clientChannel.writeInbound(new ClientEnvelope(ServiceType.AUTH, MessageType.PING, p))).isFalse();
        assertThat(p.refCnt()).isEqualTo(1);
      }

      ByteBuf overflowPayload = clientChannel.alloc().buffer(4).writeInt(999);
      assertThat(clientChannel.writeInbound(new ClientEnvelope(ServiceType.AUTH, MessageType.PING, overflowPayload))).isFalse();
      assertThat(overflowPayload.refCnt()).isZero();

      GatewayErrorResponse err = decodeOutboundError(clientChannel);
      assertThat(err.errorCode()).isEqualTo(GatewayErrorResponse.ERROR_RATE_LIMITED);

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
    GatewayClientSession session = new GatewayClientSession(102L, null, 100, 100);
    clientChannel.attr(GatewayClientSession.KEY).set(session);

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
    GatewayClientSession session = new GatewayClientSession(200L, null, 100, 100);
    IndexedPacketRouter controlRouter = new IndexedPacketRouter();
    AtomicBoolean controlHandled = new AtomicBoolean(false);
    controlRouter.register(MessageType.CTRL_SET_AUTH_STATE, (ctx, msg) -> controlHandled.set(true));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    EmbeddedChannel backendChannel = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, controlRouter));
    try {
      verifyControlRelayConsumedWithoutLeak(backendChannel, controlHandled);
      verifyPassThroughRelay(backendChannel, clientChannel);
      verifyDownstreamWriteFailureNoLeak(session, controlRouter);
      verifyInactiveClientDropNoLeak(clientChannel, backendChannel);
    } finally {
      backendChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  private static void verifyControlRelayConsumedWithoutLeak(EmbeddedChannel backendChannel, AtomicBoolean controlHandled) {
    byte[] ctrlBytes = BackendForySerializationProvider.get().serialize(new SetSessionAuthStateControlMessage(true, 55L));
    ByteBuf ctrlBuf = backendChannel.alloc().buffer(ctrlBytes.length).writeBytes(ctrlBytes);
    assertThat(backendChannel.writeInbound(
      new BackendEnvelope(200L, 0L, ServiceType.GATEWAY, MessageType.CTRL_SET_AUTH_STATE, ctrlBuf)
    )).isFalse();
    assertThat(controlHandled.get()).isTrue();
    assertThat(ctrlBuf.refCnt()).isZero();
  }

  private static void verifyPassThroughRelay(EmbeddedChannel backendChannel, EmbeddedChannel clientChannel) {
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
  }

  private static void verifyDownstreamWriteFailureNoLeak(GatewayClientSession session, IndexedPacketRouter controlRouter) {
    EmbeddedChannel failingClient = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
      @Override
      public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        ReferenceCountUtil.release(msg);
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
  }

  private static void verifyInactiveClientDropNoLeak(EmbeddedChannel clientChannel, EmbeddedChannel backendChannel) {
    clientChannel.close().syncUninterruptibly();
    ByteBuf droppedBuf = backendChannel.alloc().buffer(4).writeInt(456);
    assertThat(backendChannel.writeInbound(
      new BackendEnvelope(200L, 1001L, ServiceType.ZONE, MessageType.PLAYER_MOVEMENT_RESPONSE, droppedBuf)
    )).isFalse();
    assertThat(droppedBuf.refCnt()).isZero();
  }

  @Test
  @DisplayName("channelWritabilityChanged recovers clientStream autoRead only when all active backend streams are writable")
  void testChannelWritabilityRecoveryNoDeadlock() {
    QuicGateway gw = createGateway(createStubConnManager(null, false));
    GatewayClientSession session = new GatewayClientSession(300L, null, 100, 100);

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec(), new GatewayInboundStreamHandler(gw));
    clientChannel.attr(GatewayClientSession.KEY).set(session);

    EmbeddedChannel backendEmb1 = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, gw.getControlRouter()));
    EmbeddedChannel backendEmb2 = new EmbeddedChannel(new GatewayBackendRelayHandler(clientChannel, session, gw.getControlRouter()));
    backendEmb1.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));
    backendEmb2.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));
    clientChannel.config().setWriteBufferWaterMark(new WriteBufferWaterMark(8, 16));

    session.getBackendStreams().put(new EndpointKey(ServiceType.AUTH, "127.0.0.1", 9991), backendEmb1);
    session.getBackendStreams().put(new EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995), backendEmb2);

    try {
      clientChannel.config().setAutoRead(false);
      backendEmb1.write(Unpooled.wrappedBuffer(new byte[32]));
      assertThat(backendEmb1.isWritable()).isFalse();

      backendEmb2.pipeline().fireChannelWritabilityChanged();
      assertThat(clientChannel.config().isAutoRead()).isFalse();

      backendEmb1.flush();
      ByteBuf drained = backendEmb1.readOutbound();
      if (drained != null) drained.release();
      assertThat(backendEmb1.isWritable()).isTrue();
      assertThat(clientChannel.config().isAutoRead()).isTrue();

      clientChannel.config().setAutoRead(false);
      clientChannel.pipeline().fireChannelWritabilityChanged();
      assertThat(clientChannel.config().isAutoRead()).isTrue();
    } finally {
      backendEmb1.finishAndReleaseAll();
      backendEmb2.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }
}

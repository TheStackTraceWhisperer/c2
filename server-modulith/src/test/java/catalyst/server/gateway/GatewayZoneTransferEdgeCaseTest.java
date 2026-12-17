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
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayZoneTransferEdgeCaseTest {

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
  @DisplayName("handleTransferRequest aborts when worldEndpoint is missing or clientStream is inactive")
  void testTransferRequestAbortsWhenPreconditionsFail() {
    GatewayClientSession session = new GatewayClientSession(501L, null, 100, 100);
    session.setCharacterId(2001L);

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    AtomicBoolean connectCalled = new AtomicBoolean(false);
    BackendConnectionManager connMgr = new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties()) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        connectCalled.set(true);
        return eventLoop.newFailedFuture(new IllegalStateException("should not connect"));
      }
    };

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(connMgr);
      ZoneTransferRequestControlMessage req = new ZoneTransferRequestControlMessage(10, 11, 0f, 0f, 0f, 0f, 0f, 500);

      // Case 1: worldEndpoint == null
      handler.handleTransferRequest(oldZoneCtx, req);
      assertThat(connectCalled.get()).isFalse();
      assertThat(decodeBackendPacket(oldZoneChannel)).isInstanceOf(ZoneTransferAbortedControlMessage.class);
      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) decodeClientPacket(clientChannel);
      assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);

      // Case 2: worldEndpoint set, but clientStream is closed
      session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));
      clientChannel.close().syncUninterruptibly();
      handler.handleTransferRequest(oldZoneCtx, req);
      assertThat(connectCalled.get()).isFalse();
      assertThat(decodeBackendPacket(oldZoneChannel)).isInstanceOf(ZoneTransferAbortedControlMessage.class);
    } finally {
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("handleTransferRequest aborts when QUIC stream creation fails on WORLD channel")
  void testTransferRequestAbortsOnStreamCreationFailure() {
    GatewayClientSession session = new GatewayClientSession(502L, null, 100, 100);
    session.setCharacterId(2002L);
    session.setWorldEndpoint(new EndpointTarget("127.0.0.1", 9996));

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    QuicChannel quicChannel = (QuicChannel) Proxy.newProxyInstance(
      QuicChannel.class.getClassLoader(),
      new Class<?>[]{QuicChannel.class},
      (proxy, method, args) -> {
        if ("createStream".equals(method.getName())) {
          return oldZoneChannel.eventLoop().newFailedFuture(new IllegalStateException("stream limit reached"));
        }
        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
      }
    );

    BackendConnectionManager connMgr = new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties()) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        return eventLoop.newSucceededFuture(quicChannel);
      }
    };

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(connMgr);
      handler.handleTransferRequest(oldZoneCtx, new ZoneTransferRequestControlMessage(10, 12, 1f, 2f, 3f, 0f, 0f, 500));
      oldZoneChannel.runPendingTasks();

      assertThat(decodeBackendPacket(oldZoneChannel)).isInstanceOf(ZoneTransferAbortedControlMessage.class);
      ZoneTransferRejectedNotification rejected = (ZoneTransferRejectedNotification) decodeClientPacket(clientChannel);
      assertThat(rejected.targetZoneId()).isEqualTo(12);
      assertThat(rejected.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);
    } finally {
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("installWorldStreamAndRelay closes duplicate stream if another active WORLD stream won the race")
  void testInstallWorldStreamClosesDuplicateOnRace() {
    GatewayClientSession session = new GatewayClientSession(503L, null, 100, 100);
    session.setCharacterId(2003L);
    EndpointTarget worldEp = new EndpointTarget("127.0.0.1", 9996);
    session.setWorldEndpoint(worldEp);

    EmbeddedChannel clientChannel = new EmbeddedChannel(new ClientEnvelopeCodec());
    session.setClientStreamChannel(clientChannel);

    EmbeddedChannel oldZoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    oldZoneChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext oldZoneCtx = oldZoneChannel.pipeline().lastContext();

    EmbeddedChannel newWorldBacking = new EmbeddedChannel(new BackendEnvelopeCodec());
    QuicStreamChannel newStreamProxy = (QuicStreamChannel) Proxy.newProxyInstance(
      QuicStreamChannel.class.getClassLoader(),
      new Class<?>[]{QuicStreamChannel.class},
      (proxy, method, args) -> {
        Method target = newWorldBacking.getClass().getMethod(method.getName(), method.getParameterTypes());
        return target.invoke(newWorldBacking, args);
      }
    );

    EmbeddedChannel winnerWorldChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    EndpointKey worldKey =
      new EndpointKey(ServiceType.WORLD, "127.0.0.1", 9996);

    QuicChannel quicChannel = (QuicChannel) Proxy.newProxyInstance(
      QuicChannel.class.getClassLoader(),
      new Class<?>[]{QuicChannel.class},
      (proxy, method, args) -> {
        if ("createStream".equals(method.getName())) {
          Promise<QuicStreamChannel> p = oldZoneChannel.eventLoop().newPromise();
          // Simulate another request installing winnerWorldChannel before stream creation completes
          session.getBackendStreams().put(worldKey, winnerWorldChannel);
          p.setSuccess(newStreamProxy);
          return p;
        }
        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
      }
    );

    BackendConnectionManager connMgr = new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties()) {
      @Override
      public Future<QuicChannel> getConnection(short serviceId, String host, int port, EventLoop eventLoop) {
        return eventLoop.newSucceededFuture(quicChannel);
      }
    };

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(connMgr);
      handler.setControlRouter(new IndexedPacketRouter());
      ZoneTransferRequestControlMessage req = new ZoneTransferRequestControlMessage(20, 21, 1f, 2f, 3f, 0f, 0f, 500);

      handler.handleTransferRequest(oldZoneCtx, req);
      oldZoneChannel.runPendingTasks();

      assertThat(session.getBackendStreams().get(worldKey)).isSameAs(winnerWorldChannel);
      assertThat(newWorldBacking.isOpen()).isFalse();
      assertThat(decodeBackendPacket(winnerWorldChannel)).isEqualTo(req);
    } finally {
      winnerWorldChannel.finishAndReleaseAll();
      newWorldBacking.finishAndReleaseAll();
      oldZoneChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("handleTransferAborted relays to active zone stream and ignores missing/inactive streams")
  void testHandleTransferAbortedRelaysToActiveZoneStream() {
    GatewayClientSession session = new GatewayClientSession(504L, null, 100, 100);
    session.setCharacterId(2004L);
    session.setZoneEndpoint(new EndpointTarget("127.0.0.1", 9995));

    EmbeddedChannel zoneChannel = new EmbeddedChannel(new BackendEnvelopeCodec());
    session.getBackendStreams().put(
      new EndpointKey(ServiceType.ZONE, "127.0.0.1", 9995),
      zoneChannel
    );

    EmbeddedChannel worldChannel = new EmbeddedChannel(new BackendEnvelopeCodec(), new ChannelInboundHandlerAdapter());
    worldChannel.attr(GatewayClientSession.KEY).set(session);
    ChannelHandlerContext worldCtx = worldChannel.pipeline().lastContext();

    try {
      SetSessionZoneHandler handler = new SetSessionZoneHandler(
        new BackendConnectionManager(new LoginServerProperties(), new LobbyServerProperties()));
      ZoneTransferAbortedControlMessage aborted = new ZoneTransferAbortedControlMessage(10, 11, "zone full");

      handler.handleTransferAborted(worldCtx, aborted);
      assertThat(decodeBackendPacket(zoneChannel)).isEqualTo(aborted);

      zoneChannel.close().syncUninterruptibly();
      handler.handleTransferAborted(worldCtx, aborted);
      assertThat((Object) zoneChannel.readOutbound()).isNull();
    } finally {
      zoneChannel.finishAndReleaseAll();
      worldChannel.finishAndReleaseAll();
    }
  }
}

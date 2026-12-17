package catalyst.server.gateway;

import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.server.gateway.backend.BackendStreamFactory;
import catalyst.server.gateway.backend.GatewayBackendRelayHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.protocol.BackendEnvelopeCodec;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.incubator.codec.quic.QuicStreamType;
import io.netty.util.ResourceLeakDetector;
import io.netty.util.concurrent.Promise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayBackendStreamFactoryTest {

  @BeforeAll
  static void enableParanoid() {
    ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
  }

  @Test
  @DisplayName("configurePipeline installs watermark, framing codecs, BackendEnvelopeCodec, and GatewayBackendRelayHandler")
  void testConfigurePipelineInstallsExpectedHandlersAndWatermark() {
    EmbeddedChannel clientChannel = new EmbeddedChannel();
    EmbeddedChannel backendChannel = new EmbeddedChannel();
    GatewayClientSession session = new GatewayClientSession(10L, null, 100, 100);
    IndexedPacketRouter router = new IndexedPacketRouter();

    try {
      BackendStreamFactory.configurePipeline(backendChannel, clientChannel, session, router);

      WriteBufferWaterMark wm = backendChannel.config().getWriteBufferWaterMark();
      assertThat(wm.low()).isEqualTo(32 * 1024);
      assertThat(wm.high()).isEqualTo(64 * 1024);

      List<ChannelHandler> handlers = new ArrayList<>();
      backendChannel.pipeline().forEach(entry -> handlers.add(entry.getValue()));
      assertThat(handlers).hasSize(4);
      assertThat(handlers.get(0)).isInstanceOf(LengthFieldBasedFrameDecoder.class);
      assertThat(handlers.get(1)).isInstanceOf(LengthFieldPrepender.class);
      assertThat(handlers.get(2)).isInstanceOf(BackendEnvelopeCodec.class);
      assertThat(handlers.get(3)).isInstanceOf(GatewayBackendRelayHandler.class);
    } finally {
      backendChannel.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("openBidirectionalStream delegates to QuicChannel.createStream with BIDIRECTIONAL type and ChannelInitializer")
  void testOpenBidirectionalStreamPassesTypeAndInitializer() {
    EmbeddedChannel clientChannel = new EmbeddedChannel();
    EmbeddedChannel streamBacking = new EmbeddedChannel();
    GatewayClientSession session = new GatewayClientSession(11L, null, 100, 100);
    IndexedPacketRouter router = new IndexedPacketRouter();

    AtomicReference<QuicStreamType> capturedType = new AtomicReference<>();
    AtomicReference<ChannelHandler> capturedHandler = new AtomicReference<>();

    QuicChannel quicChannel = (QuicChannel) Proxy.newProxyInstance(
      QuicChannel.class.getClassLoader(),
      new Class<?>[]{QuicChannel.class},
      (proxy, method, args) -> {
        if ("createStream".equals(method.getName()) && args != null && args.length >= 2) {
          capturedType.set((QuicStreamType) args[0]);
          capturedHandler.set((ChannelHandler) args[1]);
          Promise<QuicStreamChannel> p = streamBacking.eventLoop().newPromise();
          return p;
        }
        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
      }
    );

    try {
      BackendStreamFactory.openBidirectionalStream(quicChannel, clientChannel, session, router);
      assertThat(capturedType.get()).isEqualTo(QuicStreamType.BIDIRECTIONAL);
      assertThat(capturedHandler.get()).isInstanceOf(ChannelInitializer.class);
    } finally {
      streamBacking.finishAndReleaseAll();
      clientChannel.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("runOnEventLoop runs inline on null or inEventLoop, dispatches off-loop, and skips when shutting down")
  void testRunOnEventLoopBehavior() throws Exception {
    AtomicBoolean ranOnNull = new AtomicBoolean(false);
    BackendStreamFactory.runOnEventLoop(null, () -> ranOnNull.set(true));
    assertThat(ranOnNull.get()).isTrue();

    EventLoop loop = new DefaultEventLoop();
    try {
      // Off-event-loop execution schedules onto loop thread
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<Thread> execThread = new AtomicReference<>();
      BackendStreamFactory.runOnEventLoop(loop, () -> {
        execThread.set(Thread.currentThread());
        latch.countDown();
      });
      assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(execThread.get()).isNotSameAs(Thread.currentThread());

      // In-event-loop execution runs synchronously on loop thread
      AtomicBoolean ranInlineInsideLoop = new AtomicBoolean(false);
      loop.submit(() -> {
        AtomicBoolean ranImmediately = new AtomicBoolean(false);
        BackendStreamFactory.runOnEventLoop(loop, () -> ranImmediately.set(true));
        ranInlineInsideLoop.set(ranImmediately.get());
      }).sync();
      assertThat(ranInlineInsideLoop.get()).isTrue();

      // Shutting down eventLoop skips off-loop task cleanly
      loop.shutdownGracefully().sync();
      AtomicBoolean ranAfterShutdown = new AtomicBoolean(false);
      BackendStreamFactory.runOnEventLoop(loop, () -> ranAfterShutdown.set(true));
      assertThat(ranAfterShutdown.get()).isFalse();
    } finally {
      loop.shutdownGracefully().sync();
    }
  }
}

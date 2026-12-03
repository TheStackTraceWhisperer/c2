package com.example.gateway;

import com.example.common.handler.IndexedPacketRouter;
import com.example.common.protocol.ProtocolConstants;
import com.example.gateway.session.ClientSession;
import com.example.server.protocol.BackendEnvelopeCodec;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoop;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.incubator.codec.quic.QuicStreamType;
import io.netty.util.concurrent.Future;

import java.util.Objects;

/**
 * Shared factory and Netty event-loop helpers for gateway-to-backend QUIC streams.
 */
public final class BackendStreamFactory {

  public static final WriteBufferWaterMark DEFAULT_WRITE_BUFFER_WATER_MARK =
    new WriteBufferWaterMark(32 * 1024, 64 * 1024);

  private BackendStreamFactory() {}

  /**
   * Builds a {@link ChannelInitializer} that installs framing, backend envelope codec, and relay handler.
   */
  public static ChannelInitializer<QuicStreamChannel> createStreamInitializer(
      Channel clientStreamChannel,
      ClientSession session,
      IndexedPacketRouter controlRouter) {
    return new ChannelInitializer<>() {
      @Override
      protected void initChannel(QuicStreamChannel ch) {
        configurePipeline(ch, clientStreamChannel, session, controlRouter);
      }
    };
  }

  /**
   * Configures write-buffer watermarks and the backend stream pipeline on the given channel.
   */
  public static void configurePipeline(
      Channel ch,
      Channel clientStreamChannel,
      ClientSession session,
      IndexedPacketRouter controlRouter) {
    Objects.requireNonNull(ch, "ch must not be null");
    ch.config().setWriteBufferWaterMark(DEFAULT_WRITE_BUFFER_WATER_MARK);
    ch.pipeline().addLast(
      new LengthFieldBasedFrameDecoder(ProtocolConstants.MAX_FRAME_LENGTH, 0, 4, 0, 4),
      new LengthFieldPrepender(4),
      new BackendEnvelopeCodec(),
      new GatewayBackendRelayHandler(clientStreamChannel, session, controlRouter)
    );
  }

  /**
   * Opens a bidirectional QUIC stream on {@code backendQuicChannel} with the standard backend relay pipeline.
   */
  public static Future<QuicStreamChannel> openBidirectionalStream(
      QuicChannel backendQuicChannel,
      Channel clientStreamChannel,
      ClientSession session,
      IndexedPacketRouter controlRouter) {
    Objects.requireNonNull(backendQuicChannel, "backendQuicChannel must not be null");
    return backendQuicChannel.createStream(
      QuicStreamType.BIDIRECTIONAL,
      createStreamInitializer(clientStreamChannel, session, controlRouter)
    );
  }

  /**
   * Executes {@code task} immediately if already on {@code eventLoop} (or when {@code eventLoop} is null);
   * otherwise schedules it on {@code eventLoop} unless it is shutting down.
   */
  public static void runOnEventLoop(EventLoop eventLoop, Runnable task) {
    Objects.requireNonNull(task, "task must not be null");
    if (eventLoop == null || eventLoop.inEventLoop()) {
      task.run();
    } else if (!eventLoop.isShuttingDown()) {
      eventLoop.execute(task);
    }
  }
}

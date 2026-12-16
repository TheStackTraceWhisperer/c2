package catalyst.server.support;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Provides real Netty {@link EmbeddedChannel} and {@link ChannelHandlerContext} handles
 * (with real {@code executor()}, pipeline, and {@code close()}) for handler/engine tests.
 */
public final class TestEmbeddedChannelUtil {

  private TestEmbeddedChannelUtil() {}

  public record ChannelHarness(
    EmbeddedChannel channel,
    ChannelHandlerContext ctx,
    List<Object> outbound
  ) implements AutoCloseable {

    public void drain() {
      channel.runPendingTasks();
    }

    @Override
    public void close() {
      channel.finishAndReleaseAll();
    }
  }

  public static ChannelHarness createHarness() {
    List<Object> outbound = new CopyOnWriteArrayList<>();
    EmbeddedChannel ch = new EmbeddedChannel(
      new ChannelOutboundHandlerAdapter() {
        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
          outbound.add(msg);
          super.write(ctx, msg, promise);
        }
      },
      new ChannelInboundHandlerAdapter()
    );
    ChannelHandlerContext ctx = ch.pipeline().lastContext();
    return new ChannelHarness(ch, ctx, outbound);
  }
}

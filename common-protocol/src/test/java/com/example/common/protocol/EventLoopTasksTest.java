package com.example.common.protocol;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.DefaultEventExecutor;
import io.netty.util.concurrent.EventExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventLoopTasksTest {

  @Test
  @DisplayName("runOnEventLoop runs inline on null or inEventLoop, dispatches off-loop, and skips when shutting down")
  void testRunOnEventLoop() throws Exception {
    AtomicBoolean ranOnNull = new AtomicBoolean(false);
    EventLoopTasks.runOnEventLoop(null, () -> ranOnNull.set(true));
    assertThat(ranOnNull.get()).isTrue();

    EventLoop loop = new DefaultEventLoop();
    try {
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<Thread> execThread = new AtomicReference<>();
      EventLoopTasks.runOnEventLoop(loop, () -> {
        execThread.set(Thread.currentThread());
        latch.countDown();
      });
      assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(execThread.get()).isNotSameAs(Thread.currentThread());

      AtomicBoolean ranInlineInsideLoop = new AtomicBoolean(false);
      loop.submit(() -> {
        AtomicBoolean ranImmediately = new AtomicBoolean(false);
        EventLoopTasks.runOnEventLoop(loop, () -> ranImmediately.set(true));
        ranInlineInsideLoop.set(ranImmediately.get());
      }).sync();
      assertThat(ranInlineInsideLoop.get()).isTrue();

      loop.shutdownGracefully().sync();
      AtomicBoolean ranAfterShutdown = new AtomicBoolean(false);
      EventLoopTasks.runOnEventLoop(loop, () -> ranAfterShutdown.set(true));
      assertThat(ranAfterShutdown.get()).isFalse();
    } finally {
      loop.shutdownGracefully().sync();
    }
  }

  @Test
  @DisplayName("runOnExecutor runs inline on null or inEventLoop, dispatches off-loop, and skips when shutting down")
  void testRunOnExecutor() throws Exception {
    AtomicBoolean ranOnNull = new AtomicBoolean(false);
    EventLoopTasks.runOnExecutor(null, () -> ranOnNull.set(true));
    assertThat(ranOnNull.get()).isTrue();

    EventExecutor executor = new DefaultEventExecutor();
    try {
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<Thread> execThread = new AtomicReference<>();
      EventLoopTasks.runOnExecutor(executor, () -> {
        execThread.set(Thread.currentThread());
        latch.countDown();
      });
      assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(execThread.get()).isNotSameAs(Thread.currentThread());

      AtomicBoolean ranInline = new AtomicBoolean(false);
      executor.submit(() -> {
        AtomicBoolean ranImmediately = new AtomicBoolean(false);
        EventLoopTasks.runOnExecutor(executor, () -> ranImmediately.set(true));
        ranInline.set(ranImmediately.get());
      }).sync();
      assertThat(ranInline.get()).isTrue();

      executor.shutdownGracefully().sync();
      AtomicBoolean ranAfterShutdown = new AtomicBoolean(false);
      EventLoopTasks.runOnExecutor(executor, () -> ranAfterShutdown.set(true));
      assertThat(ranAfterShutdown.get()).isFalse();
    } finally {
      executor.shutdownGracefully().sync();
    }
  }

  @Test
  @DisplayName("runOnChannelEventLoop is a no-op for null ctx and executes via ctx.executor() otherwise")
  void testRunOnChannelEventLoop() {
    AtomicBoolean ranOnNullCtx = new AtomicBoolean(false);
    EventLoopTasks.runOnChannelEventLoop(null, () -> ranOnNullCtx.set(true));
    assertThat(ranOnNullCtx.get()).isFalse();

    assertThatThrownBy(() -> EventLoopTasks.runOnChannelEventLoop(null, null))
      .isInstanceOf(NullPointerException.class);

    ChannelInboundHandlerAdapter handler = new ChannelInboundHandlerAdapter();
    EmbeddedChannel channel = new EmbeddedChannel(handler);
    try {
      ChannelHandlerContext ctx = channel.pipeline().context(handler);
      AtomicBoolean ranOnCtx = new AtomicBoolean(false);
      EventLoopTasks.runOnChannelEventLoop(ctx, () -> ranOnCtx.set(true));
      channel.runPendingTasks();
      assertThat(ranOnCtx.get()).isTrue();
    } finally {
      channel.finishAndReleaseAll();
    }
  }
}

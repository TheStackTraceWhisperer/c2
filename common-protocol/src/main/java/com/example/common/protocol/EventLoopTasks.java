package com.example.common.protocol;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.EventExecutor;

import java.util.Objects;

/**
 * Helpers for safely dispatching tasks onto Netty event loops and executors.
 */
public final class EventLoopTasks {

  private EventLoopTasks() {}

  /**
   * Executes {@code task} immediately if already on {@code eventLoop} (or when {@code eventLoop} is null);
   * otherwise schedules it on {@code eventLoop} unless it is shutting down.
   */
  public static void runOnEventLoop(EventLoop eventLoop, Runnable task) {
    runOnExecutor(eventLoop, task);
  }

  /**
   * Executes {@code task} immediately if already on {@code executor} (or when {@code executor} is null);
   * otherwise schedules it on {@code executor} unless it is shutting down.
   */
  public static void runOnExecutor(EventExecutor executor, Runnable task) {
    Objects.requireNonNull(task, "task must not be null");
    if (executor == null || executor.inEventLoop()) {
      task.run();
    } else if (!executor.isShuttingDown()) {
      executor.execute(task);
    }
  }

  /**
   * Null-safe convenience delegating to {@link #runOnExecutor(EventExecutor, Runnable)} for {@code ctx.executor()}.
   * No-op when {@code ctx} is null.
   */
  public static void runOnChannelEventLoop(ChannelHandlerContext ctx, Runnable task) {
    Objects.requireNonNull(task, "task must not be null");
    if (ctx == null) {
      return;
    }
    runOnExecutor(ctx.executor(), task);
  }
}

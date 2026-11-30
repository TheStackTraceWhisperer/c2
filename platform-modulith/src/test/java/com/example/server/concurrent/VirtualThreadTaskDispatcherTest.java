package com.example.server.concurrent;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalServerChannel;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class VirtualThreadTaskDispatcherTest {

  @Test
  @DisplayName("dispatch(Runnable) runs on virtual thread, survives exceptions, and dispatch(ctx, Runnable) forwards to event loop")
  void testDispatchExceptionHandlingAndShutdown() throws Exception {
    VirtualThreadTaskDispatcher dispatcher = new VirtualThreadTaskDispatcher();
    CountDownLatch backgroundRan = new CountDownLatch(1);
    AtomicBoolean ranOnVirtual = new AtomicBoolean(false);
    CountDownLatch followUpLatch = new CountDownLatch(1);

    DefaultEventLoop serverGroup = new DefaultEventLoop();
    DefaultEventLoop clientGroup = new DefaultEventLoop();
    AtomicReference<Throwable> caughtOnLoop = new AtomicReference<>();
    AtomicReference<Thread> handlerThread = new AtomicReference<>();
    CountDownLatch exceptionLatch = new CountDownLatch(1);
    CountDownLatch ctxReady = new CountDownLatch(1);
    AtomicReference<ChannelHandlerContext> realCtx = new AtomicReference<>();

    LocalAddress addr = new LocalAddress("vthread-dispatcher-test");
    io.netty.channel.Channel serverCh = new ServerBootstrap()
      .group(serverGroup)
      .channel(LocalServerChannel.class)
      .childHandler(new io.netty.channel.ChannelInitializer<LocalChannel>() {
        @Override
        protected void initChannel(LocalChannel ch) {
          ch.pipeline().addLast(new ChannelInboundHandlerAdapter());
        }
      })
      .bind(addr).syncUninterruptibly().channel();

    io.netty.channel.Channel clientCh = new Bootstrap()
      .group(clientGroup)
      .channel(LocalChannel.class)
      .handler(new io.netty.channel.ChannelInitializer<LocalChannel>() {
        @Override
        protected void initChannel(LocalChannel ch) {
          ch.pipeline().addLast("entry", new ChannelInboundHandlerAdapter() {
            @Override
            public void channelActive(ChannelHandlerContext ctx) {
              realCtx.set(ctx);
              ctxReady.countDown();
            }
          });
          ch.pipeline().addLast("catcher", new ChannelInboundHandlerAdapter() {
            @Override
            public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
              handlerThread.set(Thread.currentThread());
              caughtOnLoop.set(cause);
              exceptionLatch.countDown();
            }
          });
        }
      })
      .connect(addr).syncUninterruptibly().channel();

    try {
      assertThatCode(() -> dispatcher.dispatch(() -> {
        ranOnVirtual.set(Thread.currentThread().isVirtual());
        backgroundRan.countDown();
        throw new RuntimeException("boom");
      })).doesNotThrowAnyException();
      assertThat(backgroundRan.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(ranOnVirtual.get()).isTrue();

      dispatcher.dispatch(followUpLatch::countDown);
      assertThat(followUpLatch.await(2, TimeUnit.SECONDS)).isTrue();

      assertThat(ctxReady.await(2, TimeUnit.SECONDS)).isTrue();
      dispatcher.dispatch(realCtx.get(), () -> {
        throw new IllegalStateException("task-failure");
      });

      assertThat(exceptionLatch.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(caughtOnLoop.get()).isInstanceOf(IllegalStateException.class).hasMessage("task-failure");
      assertThat(handlerThread.get().isVirtual()).isFalse();
    } finally {
      clientCh.close().syncUninterruptibly();
      serverCh.close().syncUninterruptibly();
      clientGroup.shutdownGracefully().syncUninterruptibly();
      serverGroup.shutdownGracefully().syncUninterruptibly();
      dispatcher.shutdown();
    }
  }
}

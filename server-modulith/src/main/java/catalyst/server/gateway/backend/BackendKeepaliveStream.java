package catalyst.server.gateway.backend;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.MessageType;
import catalyst.protocol.NettyFraming;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.BackendEnvelope;
import catalyst.server.protocol.BackendEnvelopeCodec;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.incubator.codec.quic.QuicStreamType;
import io.netty.util.concurrent.Future;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.TimeUnit;

/**
 * Package-private keepalive stream opener for backend QUIC channels.
 */
@Slf4j
final class BackendKeepaliveStream {

  private BackendKeepaliveStream() {
  }

  static void start(QuicChannel quicChannel, EndpointKey key, long keepaliveIntervalSeconds) {
    quicChannel.createStream(QuicStreamType.BIDIRECTIONAL, new ChannelInitializer<QuicStreamChannel>() {
      @Override
      protected void initChannel(QuicStreamChannel ch) {
        ch.pipeline().addLast(
          NettyFraming.newLengthFieldDecoder(),
          NettyFraming.newLengthFieldPrepender(),
          new BackendEnvelopeCodec(),
          new IdleStateHandler(0, 0, keepaliveIntervalSeconds, TimeUnit.SECONDS),
          new KeepaliveHandler(key)
        );
      }
    }).addListener((Future<QuicStreamChannel> streamFuture) -> {
      if (!streamFuture.isSuccess()) {
        log.warn("[BACKEND-CONN-MGR] Failed to open keepalive stream for service {} ({}:{}): {}",
          key.serviceId(), key.host(), key.port(), failureMessage(streamFuture.cause()));
      }
    });
  }

  private static String failureMessage(Throwable cause) {
    return cause != null ? cause.getMessage() : "unknown";
  }

  private static final class KeepaliveHandler extends SimpleChannelInboundHandler<BackendEnvelope> {

    private final EndpointKey key;

    KeepaliveHandler(EndpointKey key) {
      this.key = key;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, BackendEnvelope msg) {
      log.trace("[BACKEND-CONN-MGR] Keepalive PONG from service {} ({}:{}) msg={}",
        key.serviceId(), key.host(), key.port(), msg.messageId());
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
      if (evt instanceof IdleStateEvent && ctx.channel().isActive()) {
        sendPing(ctx);
      } else {
        super.userEventTriggered(ctx, evt);
      }
    }

    private void sendPing(ChannelHandlerContext ctx) {
      byte[] bytes = ForySerializationProvider.get().serialize(
        new PingMessage(System.currentTimeMillis(), "keepalive")
      );
      ByteBuf payloadBuf = ctx.alloc().buffer(bytes.length).writeBytes(bytes);
      BackendEnvelope envelope = new BackendEnvelope(0L, 0L, key.serviceId(), MessageType.PING, payloadBuf);
      ctx.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
        if (!f.isSuccess()) {
          log.debug("[BACKEND-CONN-MGR] Keepalive PING failed for service {} ({}:{}): {}",
            key.serviceId(), key.host(), key.port(), failureMessage(f.cause()));
        }
      });
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
      log.debug("[BACKEND-CONN-MGR] Keepalive stream error for service {} ({}:{}): {}",
        key.serviceId(), key.host(), key.port(), cause.getMessage());
      ctx.close();
    }
  }
}

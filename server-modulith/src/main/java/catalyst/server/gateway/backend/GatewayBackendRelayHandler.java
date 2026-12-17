package catalyst.server.gateway.backend;

import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelope;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
public class GatewayBackendRelayHandler extends SimpleChannelInboundHandler<BackendEnvelope> {

  private final Channel clientStreamChannel;
  private final GatewayClientSession session;
  private final IndexedPacketRouter controlRouter;

  @Override
  protected void channelRead0(ChannelHandlerContext ctx, BackendEnvelope msg) throws Exception {
    if (msg.serviceId() == ServiceType.GATEWAY) {
      handleGatewayControl(ctx, msg);
      return;
    }

    log.info("[GATEWAY-RELAY] (Backend -> Client) Blind pass-through svc: {}, msg: {} (Session #{})",
      msg.serviceId(), msg.messageId(), msg.sessionId());

    if (!clientStreamChannel.isActive()) {
      log.warn("[GATEWAY-RELAY] Client channel inactive, dropping relay packet");
      return;
    }

    relayToClient(ctx, msg);
  }

  private void handleGatewayControl(ChannelHandlerContext ctx, BackendEnvelope msg) throws Exception {
    log.info("[GATEWAY-RELAY] Consuming control message ID: {} for Session #{}", msg.messageId(), msg.sessionId());
    if (msg.payload() == null || !msg.payload().isReadable()) {
      return;
    }
    byte[] bytes = new byte[msg.payload().readableBytes()];
    msg.payload().readBytes(bytes);
    Object controlMsg = BackendForySerializationProvider.get().deserialize(bytes);
    if (!(controlMsg instanceof PacketMessage packetMessage)) {
      return;
    }
    ctx.channel().attr(GatewayClientSession.KEY).set(session);
    if (session != null && clientStreamChannel != null) {
      session.setClientStreamChannel(clientStreamChannel);
    }
    controlRouter.route(ctx, packetMessage);
  }

  private void relayToClient(ChannelHandlerContext ctx, BackendEnvelope msg) {
    ByteBuf retainedPayload = (msg.payload() != null) ? msg.payload().retain() : null;
    ClientEnvelope clientEnvelope = new ClientEnvelope(msg.serviceId(), msg.messageId(), retainedPayload);
    clientStreamChannel.writeAndFlush(clientEnvelope).addListener((ChannelFutureListener) future -> {
      if (!future.isSuccess()) {
        Throwable cause = future.cause();
        log.error("[GATEWAY-RELAY] Failed to relay to client stream: {}",
          cause != null ? cause.getMessage() : "unknown");
      }
    });
    if (!clientStreamChannel.isWritable()) {
      ctx.channel().config().setAutoRead(false);
    }
  }

  @Override
  public void channelWritabilityChanged(ChannelHandlerContext ctx) throws Exception {
    if (ctx.channel().isWritable()) {
      if (clientStreamChannel.isActive() && allBackendStreamsWritable(session)) {
        setClientAutoRead(true);
      }
    } else if (clientStreamChannel.isActive()) {
      setClientAutoRead(false);
    }
    super.channelWritabilityChanged(ctx);
  }

  @Override
  public void channelInactive(ChannelHandlerContext ctx) throws Exception {
    log.info("[GATEWAY-RELAY] Backend stream inactive.");
    if (clientStreamChannel.isActive() && allBackendStreamsWritable(session)) {
      setClientAutoRead(true);
    }
    super.channelInactive(ctx);
  }

  public static boolean allBackendStreamsWritable(GatewayClientSession session) {
    if (session == null) {
      return true;
    }
    for (Channel stream : session.getBackendStreams().values()) {
      if (stream.isActive() && !stream.isWritable()) {
        return false;
      }
    }
    return true;
  }

  private void setClientAutoRead(boolean autoRead) {
    if (!clientStreamChannel.isActive()) {
      return;
    }
    BackendStreamFactory.runOnEventLoop(clientStreamChannel.eventLoop(), () -> {
      if (clientStreamChannel.isActive()) {
        clientStreamChannel.config().setAutoRead(autoRead);
      }
    });
  }

  @Override
  public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
    log.error("[GATEWAY-RELAY] Error: {}", cause.getMessage(), cause);
    ctx.close();
  }
}

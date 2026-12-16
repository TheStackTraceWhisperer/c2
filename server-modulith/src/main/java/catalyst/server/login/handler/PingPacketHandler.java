package catalyst.server.login.handler;

import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.handler.PacketHandler;
import catalyst.server.core.SessionContext;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class PingPacketHandler implements PacketHandler<PingMessage> {

  @Override
  public void handle(ChannelHandlerContext ctx, PingMessage packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    log.debug("[LOGIN-SERVER] Received PING from Session #{}: {} (ts: {})", sessionId, packet.message(), packet.timestamp());

    if (ctx.channel().isActive()) {
      log.debug("[LOGIN-SERVER] Replying PONG to Session #{}", sessionId);
      ctx.writeAndFlush(new PongMessage(packet.timestamp(), "PONG"));
    }
  }
}
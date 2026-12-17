package catalyst.server.gateway.handler;

import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.protocol.handler.PacketHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionCharacterHandler implements PacketHandler<SetSessionCharacterControlMessage> {

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionCharacterControlMessage msg) {
    GatewayClientSession session = ctx.channel().attr(GatewayClientSession.KEY).get();
    if (session != null) {
      session.setCharacterId(msg.characterId());
      log.info("[GATEWAY-CTRL] Session #{} bound to characterId={}",
        session.getSessionId(), msg.characterId());
    }
  }
}
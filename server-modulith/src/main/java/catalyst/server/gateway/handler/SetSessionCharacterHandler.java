package catalyst.server.gateway.handler;

import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.protocol.handler.PacketHandler;
import catalyst.server.gateway.session.ClientSession;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionCharacterHandler implements PacketHandler<SetSessionCharacterControlMessage> {

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionCharacterControlMessage msg) {
    ClientSession session = ctx.channel().attr(ClientSession.KEY).get();
    if (session != null) {
      session.setCharacterId(msg.characterId());
      log.info("[GATEWAY-CTRL] Session #{} bound to characterId={}",
        session.getSessionId(), msg.characterId());
    }
  }
}
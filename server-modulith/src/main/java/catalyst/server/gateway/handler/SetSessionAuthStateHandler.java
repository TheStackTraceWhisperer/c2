package catalyst.server.gateway.handler;

import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.protocol.handler.PacketHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionAuthStateHandler implements PacketHandler<SetSessionAuthStateControlMessage> {

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionAuthStateControlMessage msg) {
    GatewayClientSession session = ctx.channel().attr(GatewayClientSession.KEY).get();
    if (session != null) {
      session.setAuthenticated(msg.authenticated());
      session.setAccountId(msg.accountId());
      log.info("[GATEWAY-CTRL] Session #{} authentication state set to: {} (accountId: {})",
        session.getSessionId(), msg.authenticated(), msg.accountId());
    }
  }
}
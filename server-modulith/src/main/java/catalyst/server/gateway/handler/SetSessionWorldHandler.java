package catalyst.server.gateway.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SetSessionWorldControlMessage;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionWorldHandler implements PacketHandler<SetSessionWorldControlMessage> {

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionWorldControlMessage msg) {
    GatewayClientSession session = (ctx != null && ctx.channel() != null)
      ? ctx.channel().attr(GatewayClientSession.KEY).get()
      : null;

    if (session != null) {
      EndpointTarget oldEndpoint = session.getWorldEndpoint();
      int previousWorldId = session.getCurrentWorldId();

      log.info("[GATEWAY-CTRL] Binding Session #{} to World #{} ({}:{})",
        session.getSessionId(), msg.worldId(), msg.host(), msg.port());

      if (oldEndpoint != null && (oldEndpoint.port() != msg.port() || !oldEndpoint.host().equals(msg.host()))) {
        EndpointKey oldKey = new EndpointKey(ServiceType.WORLD, oldEndpoint.host(), oldEndpoint.port());
        Channel oldStream = session.getBackendStreams().remove(oldKey);
        if (oldStream != null && oldStream.isActive()) {
          oldStream.close();
        }
      }

      session.setCurrentWorldId(msg.worldId());
      session.setWorldEndpoint(new EndpointTarget(msg.host(), msg.port()));
    }
  }
}
package catalyst.client.sdk.handler;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.world.JoinWorldResponse;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class JoinWorldResponseHandler implements PacketHandler<JoinWorldResponse> {

  private final ClientState clientState;

  @Override
  public void handle(ChannelHandlerContext ctx, JoinWorldResponse packet) {
    log.info("[CLIENT-HANDLER] JoinWorldResponse received: success={}, initialZoneId={}",
      packet.success(), packet.initialZoneId());
    if (packet.success()) {
      clientState.setCurrentZoneId(packet.initialZoneId());
      clientState.setLastErrorMessage("", false);
      clientState.setConnectionState(ClientConnectionState.IN_ZONE, false);
      clientState.clearRemoteEntities();
    } else {
      log.error("[CLIENT-HANDLER] Join world rejected: {}", packet.errorMessage());
      clientState.setLastErrorMessage(packet.errorMessage());
    }
  }
}
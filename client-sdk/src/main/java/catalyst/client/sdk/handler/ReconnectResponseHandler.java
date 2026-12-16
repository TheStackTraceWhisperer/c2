package catalyst.client.sdk.handler;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.login.ReconnectResponse;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class ReconnectResponseHandler implements PacketHandler<ReconnectResponse> {

  private final ClientState clientState;

  @Override
  public void handle(ChannelHandlerContext ctx, ReconnectResponse packet) {
    log.info("[CLIENT-HANDLER] ReconnectResponse received: success={}, characterId={}",
      packet.success(), packet.characterId());

    if (packet.success()) {
      clientState.setAccountId(packet.accountId());
      if (packet.characterId() > 0L) {
        clientState.setSelectedCharacterId(packet.characterId());
        clientState.setConnectionState(ClientConnectionState.IN_WORLD);
      } else {
        clientState.setConnectionState(ClientConnectionState.AUTHENTICATED);
      }
      clientState.notifyListeners();
    } else {
      log.error("[CLIENT-HANDLER] Reconnection rejected: {}", packet.errorMessage());
      clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
    }
  }
}
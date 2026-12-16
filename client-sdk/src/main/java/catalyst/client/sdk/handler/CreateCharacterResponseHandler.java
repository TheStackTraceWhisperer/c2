package catalyst.client.sdk.handler;

import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.lobby.CreateCharacterResponse;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class CreateCharacterResponseHandler implements PacketHandler<CreateCharacterResponse> {

  private final ClientState clientState;

  @Inject
  public CreateCharacterResponseHandler(ClientState clientState) {
    this.clientState = clientState;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, CreateCharacterResponse packet) {
    log.info("[CLIENT-HANDLER] CreateCharacterResponse received: success={}, characterId={}, error='{}'",
      packet.success(), packet.characterId(), packet.errorMessage());
    if (clientState != null) {
      if (packet.success()) {
        clientState.setLastErrorMessage("");
      } else {
        clientState.setLastErrorMessage(packet.errorMessage());
      }
    }
  }
}
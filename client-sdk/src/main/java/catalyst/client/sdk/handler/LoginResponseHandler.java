package catalyst.client.sdk.handler;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.login.LoginResponse;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class LoginResponseHandler implements PacketHandler<LoginResponse> {

  private final ClientState clientState;

  @Override
  public void handle(ChannelHandlerContext ctx, LoginResponse packet) {
    log.info("[CLIENT-HANDLER] LoginResponse received: success={}, accountId={}", packet.success(), packet.accountId());

    if (packet.success()) {
      clientState.setAccountId(packet.accountId());
      clientState.setAuthToken(packet.token());
      clientState.setLastErrorMessage("", false);
      clientState.setConnectionState(ClientConnectionState.AUTHENTICATED);
    } else {
      log.error("[CLIENT-HANDLER] Login rejected: {}", packet.errorMessage());
      clientState.setLastErrorMessage(packet.errorMessage(), false);
      clientState.setConnectionState(ClientConnectionState.CONNECTED);
    }
  }
}
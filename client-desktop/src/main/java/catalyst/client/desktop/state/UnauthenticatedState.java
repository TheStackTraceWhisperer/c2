package catalyst.client.desktop.state;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.engine.service.ApplicationState;
import catalyst.client.sdk.session.ClientSession;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.desktop.ui.LoginPanel;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import io.micronaut.context.annotation.Prototype;
import jakarta.inject.Named;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.opengl.GL11;

@Slf4j
@Prototype
@Named("initial")
@RequiredArgsConstructor
public class UnauthenticatedState implements ApplicationState {

    private final LoginPanel panel;
    private final DebugLogPanel debugLog;
    private final ClientSession gateway;
    private final ClientState clientState;
    private final DesktopStateTransitions stateTransitions;
    private final ClientConfiguration clientConfiguration;

    private String host;
    private int port;

    @Override
    public void onEnter() {
        host = clientConfiguration.getGateway().getHostname();
        port = clientConfiguration.getGateway().getPort();
        debugLog.log("Ready to connect — " + host + ":" + port);
    }

    @Override
    public void onUpdate(float dt) {
        GL11.glClearColor(0.07f, 0.07f, 0.09f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

        panel.render(clientState);
        debugLog.render();

        if (panel.isLoginRequested()) {
            doLogin();
        }
        panel.clearIntents();

        // React to inbound state updates from authentication
        if (clientState.getConnectionState() == ClientConnectionState.AUTHENTICATED
                || clientState.getConnectionState() == ClientConnectionState.IN_LOBBY) {
            long accId = clientState.getAccountId();
            if (accId > 0) {
                debugLog.log("LOGIN_OK account=" + accId);
                stateTransitions.toAuthenticated(accId);
            }
        }
    }

    @Override
    public void onExit() {}

    private void doLogin() {
        debugLog.log("Connecting to " + host + ":" + port + "...");
        gateway.sendLogin(panel.getUsername(), panel.getPassword());
    }
}

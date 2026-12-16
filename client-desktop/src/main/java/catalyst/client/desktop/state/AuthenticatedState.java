package catalyst.client.desktop.state;

import catalyst.client.engine.service.ApplicationState;
import catalyst.client.sdk.session.ClientSession;
import catalyst.client.desktop.ui.CharacterPanel;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.lobby.CharacterSummary;
import io.micronaut.context.annotation.Prototype;
import lombok.RequiredArgsConstructor;
import org.lwjgl.opengl.GL11;

@Prototype
@RequiredArgsConstructor
public class AuthenticatedState implements ApplicationState {

    private final CharacterPanel panel;
    private final DebugLogPanel debugLog;
    private final ClientState clientState;
    private final ClientSession networkAdapter;
    private final DesktopStateTransitions stateTransitions;

    private long accountId;

    public void init(long accountId) {
        this.accountId = accountId;
    }

    @Override
    public void onEnter() {
        networkAdapter.sendCharacterList(accountId, clientState.getAuthToken());
    }

    @Override
    public void onUpdate(float dt) {
        GL11.glClearColor(0.07f, 0.07f, 0.09f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

        panel.render(clientState);
        debugLog.render();

        boolean transitioned = processIntents();
        panel.clearIntents();
        if (transitioned) {
            return;
        }

        // Transition when character selection completes
        Long selectedId = clientState.getSelectedCharacterId();
        if (selectedId != null) {
            CharacterSummary selectedChar = clientState.getCharacterList().stream()
                    .filter(c -> c.characterId() == selectedId)
                    .findFirst()
                    .orElse(null);

            if (selectedChar != null) {
                stateTransitions.toCharacterSelected(
                        accountId, selectedChar.characterId(), selectedChar.name(), selectedChar.zoneId());
            }
        }
    }

    @Override
    public void onExit() {}

    private boolean processIntents() {
        return LobbyCharacterIntentProcessor.processCommonIntents(
                panel,
                networkAdapter,
                clientState,
                debugLog,
                stateTransitions,
                accountId,
                "Signed out"
        );
    }
}

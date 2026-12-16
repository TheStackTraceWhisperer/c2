package catalyst.client.desktop.state;

import catalyst.client.engine.service.ApplicationState;
import catalyst.client.sdk.session.ClientSession;
import catalyst.client.desktop.ui.CharacterPanel;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import io.micronaut.context.annotation.Prototype;
import lombok.RequiredArgsConstructor;
import org.lwjgl.opengl.GL11;

@Prototype
@RequiredArgsConstructor
public class CharacterSelectedState implements ApplicationState {

    private final CharacterPanel panel;
    private final DebugLogPanel debugLog;
    private final ClientState clientState;
    private final ClientSession networkAdapter;
    private final DesktopStateTransitions stateTransitions;

    private long accountId;
    private long characterId;
    private String characterName;
    private int currentZoneId;

    public void init(long accountId, long characterId, String characterName, int currentZoneId) {
        this.accountId = accountId;
        this.characterId = characterId;
        this.characterName = characterName;
        this.currentZoneId = currentZoneId;
    }

    @Override
    public void onEnter() {
        debugLog.log("Character selected: " + characterName + " (ID=" + characterId + ", zone=" + currentZoneId + ")");
    }

    @Override
    public void onUpdate(float dt) {
        GL11.glClearColor(0.07f, 0.07f, 0.09f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

        panel.render(clientState);
        debugLog.render();

        boolean deselect = panel.isDeselectRequested();
        boolean transitioned = processIntents();
        panel.clearIntents();
        if (transitioned) {
            return;
        }

        if (deselect || clientState.getSelectedCharacterId() == null) {
            clientState.resetZoneSession();
            clientState.setSelectedCharacterId(null);
            clientState.setConnectionState(ClientConnectionState.IN_LOBBY);
            stateTransitions.toAuthenticated(accountId);
            return;
        }

        Long selectedId = clientState.getSelectedCharacterId();
        if (selectedId != null && selectedId != this.characterId) {
            var selectedChar = clientState.getCharacterList().stream()
                    .filter(c -> c.characterId() == selectedId)
                    .findFirst()
                    .orElse(null);
            if (selectedChar != null) {
                this.characterId = selectedChar.characterId();
                this.characterName = selectedChar.name();
                this.currentZoneId = selectedChar.zoneId();
            }
        }

        // Transition to InGameState when bound to zone via JoinWorldResponse
        if (clientState.getConnectionState() == ClientConnectionState.IN_ZONE) {
            int finalZone = clientState.getCurrentZoneId() > 0 ? clientState.getCurrentZoneId() : currentZoneId;
            stateTransitions.toInGame(accountId, characterId, characterName, finalZone, 5000L);
        }
    }

    @Override
    public void onExit() {}

    private boolean processIntents() {
        if (LobbyCharacterIntentProcessor.processCommonIntents(
                panel,
                networkAdapter,
                clientState,
                debugLog,
                stateTransitions,
                accountId,
                null
        )) {
            return true;
        }
        if (panel.isPlayRequested()) {
            debugLog.log("Entering world as " + characterName + " (Zone #" + currentZoneId + ")...");
            networkAdapter.sendPlay(clientState.getAuthToken());
        }
        return false;
    }
}

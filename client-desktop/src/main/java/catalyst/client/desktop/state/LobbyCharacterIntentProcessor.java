package catalyst.client.desktop.state;

import catalyst.client.sdk.session.ClientSession;
import catalyst.client.desktop.ui.CharacterPanel;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.sdk.state.ClientState;

/**
 * Shared lobby character management intent processor for authenticated and character-selected states.
 */
final class LobbyCharacterIntentProcessor {

    private LobbyCharacterIntentProcessor() {
    }

    static boolean processCommonIntents(
            CharacterPanel panel,
            ClientSession networkAdapter,
            ClientState clientState,
            DebugLogPanel debugLog,
            DesktopStateTransitions stateTransitions,
            long accountId,
            String signOutMessage
    ) {
        if (panel.isRefreshRequested()) {
            networkAdapter.sendCharacterList(accountId, clientState.getAuthToken());
        }
        if (panel.isSignOutRequested()) {
            if (signOutMessage != null && !signOutMessage.isEmpty()) {
                debugLog.log(signOutMessage);
            }
            networkAdapter.sendLogout();
            stateTransitions.toUnauthenticated();
            return true;
        }
        if (panel.getSelectCharacterId() != null) {
            networkAdapter.sendCharacterSelect(clientState.getAuthToken(), panel.getSelectCharacterId());
        }
        if (panel.getDeleteCharacterId() != null) {
            networkAdapter.sendCharacterDelete(panel.getDeleteCharacterId());
        }
        if (panel.isCreateSubmitted()) {
            int worldId = clientState.getCurrentWorldId() > 0 ? clientState.getCurrentWorldId() : 1;
            networkAdapter.sendCharacterCreate(
                    clientState.getAuthToken(),
                    worldId,
                    panel.getNewName(),
                    panel.getRaceId(),
                    panel.getGender(),
                    panel.getFaceId(),
                    panel.getHairId(),
                    panel.getSizeId(),
                    panel.getNationId(),
                    panel.getJobId()
            );
            panel.hideCreateForm();
        }
        return false;
    }
}

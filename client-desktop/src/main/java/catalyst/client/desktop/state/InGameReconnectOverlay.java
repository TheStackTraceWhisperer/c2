package catalyst.client.desktop.state;

import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.sdk.prediction.MovementController;
import catalyst.client.sdk.session.ClientSession;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.domain.character.MovementFlags;
import catalyst.protocol.world.JoinWorldResponse;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;

import java.util.function.IntConsumer;

/**
 * Renders the non-blocking reconnect overlay in {@link InGameState} when the gateway connection
 * drops unexpectedly and handles post-reconnect world/zone reattachment.
 */
final class InGameReconnectOverlay {

    private InGameReconnectOverlay() {}

    static boolean isConnectionPaused(ClientConnectionState state) {
        return state == ClientConnectionState.RECONNECTING || state == ClientConnectionState.IN_WORLD;
    }

    static void renderIfReconnecting(ClientState clientState, Runnable returnToLoginAction) {
        if (!isConnectionPaused(clientState.getConnectionState())) {
            return;
        }
        ImGui.setNextWindowPos(340, 200, ImGuiCond.Appearing);
        ImGui.setNextWindowSize(360, 140, ImGuiCond.Appearing);
        if (ImGui.begin("Reconnecting", ImGuiWindowFlags.NoCollapse)) {
            String message = clientState.getLastErrorMessage();
            if (message == null || message.isBlank()) {
                message = "Connection lost. Reconnecting to gateway...";
            }
            ImGui.textWrapped(message);
            ImGui.spacing();
            if (ImGui.button("Return to Login")) {
                returnToLoginAction.run();
            }
        }
        ImGui.end();
    }

    static void handleRejoinedWorld(
            JoinWorldResponse joinResp,
            int currentZoneId,
            long windowHandle,
            IntConsumer loadZoneAction,
            MovementController movementHandler,
            ClientState clientState,
            ClientSession networkAdapter,
            DebugLogPanel debugLog) {
        if (joinResp.initialZoneId() > 0 && joinResp.initialZoneId() != currentZoneId && windowHandle != 0L) {
            loadZoneAction.accept(joinResp.initialZoneId());
        }
        movementHandler.resetForZoneTransition(
                clientState.getX(), clientState.getY(), clientState.getZ(),
                clientState.getYaw(), clientState.getPitch()
        );
        networkAdapter.sendMovement(
                clientState.getX(), clientState.getY(), clientState.getZ(),
                0.0f, 0.0f, 0.0f,
                clientState.getYaw(), clientState.getPitch(),
                MovementFlags.IDLE,
                movementHandler.getClientTickCounter()
        );
        debugLog.log("Reconnected to Zone #" + (joinResp.initialZoneId() > 0 ? joinResp.initialZoneId() : currentZoneId));
    }
}

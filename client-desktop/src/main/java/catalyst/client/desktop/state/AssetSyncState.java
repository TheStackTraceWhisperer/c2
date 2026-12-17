package catalyst.client.desktop.state;

import catalyst.client.desktop.assets.AssetSyncCoordinator;
import catalyst.client.desktop.assets.AssetSyncSnapshot;
import catalyst.client.desktop.assets.AssetSyncStatus;
import catalyst.client.desktop.ui.AssetSyncPanel;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.engine.service.ApplicationState;
import io.micronaut.context.annotation.Prototype;
import jakarta.inject.Named;
import lombok.RequiredArgsConstructor;
import org.lwjgl.opengl.GL11;

import java.nio.file.Path;

/**
 * Initial application state verifying/installing FFXI game files before presenting {@link UnauthenticatedState}.
 */
@Prototype
@Named("initial")
@RequiredArgsConstructor
public class AssetSyncState implements ApplicationState {

    private final AssetSyncCoordinator coordinator;
    private final AssetSyncPanel panel;
    private final DebugLogPanel debugLog;
    private final DesktopStateTransitions stateTransitions;

    @Override
    public void onEnter() {
        coordinator.startIfNeeded();
        AssetSyncSnapshot snapshot = coordinator.snapshot();
        if (snapshot.status() == AssetSyncStatus.AWAITING_SETUP) {
            debugLog.log("No FFXI install found at " + snapshot.installDir() + "; waiting for setup choice");
        } else if (snapshot.status() == AssetSyncStatus.WORKING) {
            debugLog.log("Checking for game updates in " + snapshot.installDir());
        }
    }

    @Override
    public void onUpdate(float dt) {
        GL11.glClearColor(0.07f, 0.07f, 0.09f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

        AssetSyncSnapshot snapshot = coordinator.snapshot();
        if (snapshot.status() == AssetSyncStatus.READY) {
            stateTransitions.toUnauthenticated();
            return;
        }

        panel.render(snapshot);
        debugLog.render();
        handlePanelIntents();
    }

    private void handlePanelIntents() {
        if (panel.isDownloadRequested()) {
            debugLog.log("Starting Square Enix CDN download & install...");
            coordinator.startDownloadAndInstall();
        } else if (panel.isImportRequested()) {
            String path = panel.getImportPath();
            if (!path.isEmpty()) {
                debugLog.log("Importing existing FFXI installation from " + path);
                coordinator.startImportExisting(Path.of(path));
            }
        } else if (panel.isRetryRequested()) {
            coordinator.retry();
        } else if (panel.isBackToSetupRequested()) {
            coordinator.backToSetup();
        } else if (panel.isContinueRequested()) {
            coordinator.skipToLogin();
        }
        panel.clearIntents();
    }

    @Override
    public void onExit() {
    }
}

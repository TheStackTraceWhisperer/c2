package catalyst.client.desktop.ui;

import catalyst.client.desktop.assets.AssetSyncSnapshot;
import catalyst.client.desktop.assets.AssetSyncStatus;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImString;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;

import java.util.Locale;

/**
 * ImGui overlay for first-run FFXI setup (Square Enix CDN download / existing-folder import / update progress).
 */
@Prototype
public class AssetSyncPanel {

    private final ImString importPathInput = new ImString(512);
    private boolean importPathInitialized;

    @Getter private boolean downloadRequested;
    @Getter private boolean importRequested;
    @Getter private boolean retryRequested;
    @Getter private boolean backToSetupRequested;
    @Getter private boolean continueRequested;

    public void render(AssetSyncSnapshot snapshot) {
        if (!importPathInitialized && !snapshot.detectedExistingDir().isEmpty()) {
            importPathInput.set(snapshot.detectedExistingDir());
            importPathInitialized = true;
        }

        ImGui.setNextWindowPos(20, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(640, 300, ImGuiCond.Once);
        ImGui.begin("Catalyst — Game Data Setup");

        ImGui.textWrapped("Install directory: " + snapshot.installDir());
        ImGui.separator();

        if (snapshot.status() == AssetSyncStatus.AWAITING_SETUP) {
            renderAwaitingSetup();
        } else if (snapshot.status() == AssetSyncStatus.FAILED) {
            renderFailure(snapshot);
        } else {
            renderWorking(snapshot);
        }

        ImGui.end();
    }

    public String getImportPath() {
        return importPathInput.get().trim();
    }

    public void clearIntents() {
        downloadRequested = false;
        importRequested = false;
        retryRequested = false;
        backToSetupRequested = false;
        continueRequested = false;
    }

    private void renderAwaitingSetup() {
        ImGui.textWrapped(
                "No retail Final Fantasy XI installation was found here. "
                        + "Catalyst can download the free official setup archive (~7.2 GB, resumable, "
                        + "no PlayOnline account required) directly from Square Enix and patch it to current retail.");
        ImGui.spacing();
        if (ImGui.button("Download & Install FFXI (~7.2 GB)")) {
            downloadRequested = true;
        }
        ImGui.spacing();
        ImGui.separator();
        ImGui.text("Or import an existing FINAL FANTASY XI folder:");
        ImGui.inputText("Folder Path", importPathInput);
        if (ImGui.button("Import & Update Existing Folder")) {
            importRequested = true;
        }
        ImGui.sameLine();
        if (ImGui.button("Continue Anyway")) {
            continueRequested = true;
        }
    }

    private void renderWorking(AssetSyncSnapshot snapshot) {
        String phase = snapshot.phase().isEmpty() ? "Preparing" : snapshot.phase();
        ImGui.text(phase + "...");
        ImGui.spacing();
        ImGui.progressBar(snapshot.progressFraction(), -1.0f, 0.0f, formatBytesOverlay(snapshot));
        ImGui.spacing();
        ImGui.textDisabled("Closing now stops safely; downloads resume where they left off.");
    }

    private void renderFailure(AssetSyncSnapshot snapshot) {
        ImGui.textColored(1.0f, 0.25f, 0.25f, 1.0f, "Setup failed: " + snapshot.errorMessage());
        ImGui.spacing();
        if (ImGui.button("Retry")) {
            retryRequested = true;
        }
        ImGui.sameLine();
        if (ImGui.button("Back to Setup")) {
            backToSetupRequested = true;
        }
        ImGui.sameLine();
        if (ImGui.button("Continue Anyway")) {
            continueRequested = true;
        }
    }

    private static String formatBytesOverlay(AssetSyncSnapshot snapshot) {
        if (snapshot.totalBytes() <= 0L) {
            return snapshot.phase().isEmpty() ? "Working..." : snapshot.phase();
        }
        double doneMb = snapshot.doneBytes() / (1024.0 * 1024.0);
        double totalMb = snapshot.totalBytes() / (1024.0 * 1024.0);
        if (totalMb >= 1024.0) {
            return String.format(Locale.ROOT, "%.2f / %.2f GB", doneMb / 1024.0, totalMb / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f / %.1f MB", doneMb, totalMb);
    }
}

package catalyst.client.desktop.assets;

import catalyst.patch.install.InstallProgress;
import catalyst.patch.install.InstallProgressListener;
import catalyst.patch.sync.PatchSyncResult;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AssetSyncCoordinatorTest {

    @Test
    void runsIncrementalUpdateWhenAlreadyInstalled(@TempDir Path tempDir) {
        AtomicInteger updates = new AtomicInteger();
        AssetSetupBackend backend = new AssetSetupBackend() {
            @Override
            public boolean isInstalled(Path installDir) {
                return true;
            }

            @Override
            public PatchSyncResult downloadAndInstall(Path installDir, InstallProgressListener listener) {
                throw new AssertionError("Should not run full install");
            }

            @Override
            public PatchSyncResult importExisting(
                    Path sourceDir, Path installDir, InstallProgressListener listener) {
                throw new AssertionError("Should not import");
            }

            @Override
            public PatchSyncResult updateExisting(Path installDir, InstallProgressListener listener) {
                updates.incrementAndGet();
                listener.onProgress(new InstallProgress("Checking for game updates", 0L, 0L));
                return new PatchSyncResult("30261204_0", true, 0, 0, 0L);
            }
        };

        AssetSyncCoordinator coordinator = new AssetSyncCoordinator(() -> tempDir, () -> "", backend);
        coordinator.startIfNeeded();

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(coordinator.snapshot().status()).isEqualTo(AssetSyncStatus.READY));
        assertThat(updates.get()).isEqualTo(1);
    }

    @Test
    void awaitsSetupOnFreshInstallThenHandlesDownloadRetryBackAndImport(@TempDir Path tempDir) {
        AtomicInteger dlAttempts = new AtomicInteger();
        AssetSetupBackend backend = new AssetSetupBackend() {
            @Override
            public boolean isInstalled(Path installDir) {
                return false;
            }

            @Override
            public PatchSyncResult downloadAndInstall(Path installDir, InstallProgressListener listener)
                    throws IOException {
                if (dlAttempts.incrementAndGet() == 1) {
                    throw new IOException("network reset");
                }
                listener.onProgress(new InstallProgress("Downloading from Square Enix (part 1 of 5)", 50L, 100L));
                return new PatchSyncResult("30261204_0", false, 5, 0, 50L);
            }

            @Override
            public PatchSyncResult importExisting(
                    Path sourceDir, Path installDir, InstallProgressListener listener) {
                return new PatchSyncResult("30261204_0", false, 2, 0, 25L);
            }

            @Override
            public PatchSyncResult updateExisting(Path installDir, InstallProgressListener listener) {
                return new PatchSyncResult("30261204_0", true, 0, 0, 0L);
            }
        };

        AssetSyncCoordinator coordinator = new AssetSyncCoordinator(
                () -> tempDir, () -> "/wine/ffxi", backend);
        coordinator.startIfNeeded();
        assertThat(coordinator.snapshot().status()).isEqualTo(AssetSyncStatus.AWAITING_SETUP);
        assertThat(coordinator.snapshot().detectedExistingDir()).isEqualTo("/wine/ffxi");

        coordinator.startDownloadAndInstall();
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(coordinator.snapshot().status()).isEqualTo(AssetSyncStatus.FAILED));
        assertThat(coordinator.snapshot().errorMessage()).contains("network reset");

        coordinator.backToSetup();
        assertThat(coordinator.snapshot().status()).isEqualTo(AssetSyncStatus.AWAITING_SETUP);

        coordinator.startDownloadAndInstall();
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(coordinator.snapshot().status()).isEqualTo(AssetSyncStatus.READY));

        // Fresh coordinator verifies import + skipToLogin
        AssetSyncCoordinator importCoord = new AssetSyncCoordinator(() -> tempDir, () -> "", backend);
        importCoord.startImportExisting(tempDir.resolve("existing"));
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(importCoord.snapshot().status()).isEqualTo(AssetSyncStatus.READY));

        AssetSyncCoordinator skipCoord = new AssetSyncCoordinator(() -> tempDir, () -> "", backend);
        skipCoord.startIfNeeded();
        skipCoord.skipToLogin();
        assertThat(skipCoord.snapshot().status()).isEqualTo(AssetSyncStatus.READY);
    }
}

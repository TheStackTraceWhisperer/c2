package catalyst.client.desktop.assets;

import catalyst.dat.config.FfxiPathConfig;
import catalyst.patch.install.FfxiBaseInstaller;
import catalyst.patch.install.InstallProgress;
import catalyst.patch.sync.PatchSyncResult;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Coordinates first-run FFXI base installation, existing-folder import, and incremental POLP updates.
 */
@Slf4j
@Singleton
public final class AssetSyncCoordinator {

    private static final String LUTRIS_RELATIVE_PATH =
            "Games/final-fantasy-xi-online/drive_c/Program Files (x86)/PlayOnline/SquareEnix/FINAL FANTASY XI";

    private enum Operation {
        UPDATE,
        DOWNLOAD_AND_INSTALL,
        IMPORT_EXISTING
    }

    private final Supplier<Path> installDirSupplier;
    private final Supplier<String> existingDirDetector;
    private final AssetSetupBackend backend;
    private final AtomicReference<AssetSyncSnapshot> state = new AtomicReference<>();
    private volatile Thread workerThread;
    private Operation lastOperation = Operation.UPDATE;
    private Path lastImportSource;

    @Inject
    public AssetSyncCoordinator() {
        this(
                FfxiPathConfig::resolveFfxiInstallDirectory,
                AssetSyncCoordinator::detectLutrisInstall,
                AssetSetupBackend.defaultBackend()
        );
    }

    AssetSyncCoordinator(
            Supplier<Path> installDirSupplier,
            Supplier<String> existingDirDetector,
            AssetSetupBackend backend
    ) {
        this.installDirSupplier = installDirSupplier;
        this.existingDirDetector = existingDirDetector;
        this.backend = backend;
        this.state.set(initialSnapshot(installDirSupplier.get(), existingDirDetector.get()));
    }

    public AssetSyncSnapshot snapshot() {
        return state.get();
    }

    public synchronized void startIfNeeded() {
        AssetSyncStatus current = state.get().status();
        if (current == AssetSyncStatus.WORKING || current == AssetSyncStatus.READY) {
            return;
        }
        Path installDir = installDirSupplier.get();
        if (backend.isInstalled(installDir)) {
            log.info("[ASSETS] Found FFXI install in {}; checking PlayOnline for updates", installDir);
            launchWorker(Operation.UPDATE, installDir, null, "Checking for game updates");
            return;
        }
        String detected = existingDirDetector.get();
        log.info("[ASSETS] No complete FFXI install in {}; awaiting first-run setup choice", installDir);
        state.set(new AssetSyncSnapshot(
                AssetSyncStatus.AWAITING_SETUP, installDir, "", 0L, 0L, "", detected));
    }

    public synchronized void startDownloadAndInstall() {
        if (state.get().status() == AssetSyncStatus.WORKING) {
            return;
        }
        Path installDir = installDirSupplier.get();
        launchWorker(
                Operation.DOWNLOAD_AND_INSTALL,
                installDir,
                null,
                "Preparing Square Enix CDN download");
    }

    public synchronized void startImportExisting(Path sourceDir) {
        if (state.get().status() == AssetSyncStatus.WORKING) {
            return;
        }
        Path installDir = installDirSupplier.get();
        launchWorker(
                Operation.IMPORT_EXISTING,
                installDir,
                sourceDir,
                "Importing existing FFXI installation");
    }

    public synchronized void retry() {
        if (state.get().status() != AssetSyncStatus.FAILED) {
            return;
        }
        Path installDir = installDirSupplier.get();
        if (lastOperation == Operation.DOWNLOAD_AND_INSTALL) {
            startDownloadAndInstall();
        } else if (lastOperation == Operation.IMPORT_EXISTING && lastImportSource != null) {
            startImportExisting(lastImportSource);
        } else {
            launchWorker(Operation.UPDATE, installDir, null, "Checking for game updates");
        }
    }

    public synchronized void backToSetup() {
        if (state.get().status() != AssetSyncStatus.FAILED) {
            return;
        }
        state.set(new AssetSyncSnapshot(
                AssetSyncStatus.AWAITING_SETUP,
                installDirSupplier.get(),
                "",
                0L,
                0L,
                "",
                existingDirDetector.get()));
    }

    public synchronized void skipToLogin() {
        if (state.get().status() != AssetSyncStatus.READY) {
            Path installDir = state.get().installDir();
            log.warn("[ASSETS] Continuing to login without completed asset setup in {}", installDir);
            state.set(readySnapshot(installDir));
        }
    }

    @PreDestroy
    public void shutdown() {
        Thread thread = this.workerThread;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void launchWorker(
            Operation op, Path installDir, Path importSource, String initialPhase) {
        this.lastOperation = op;
        this.lastImportSource = importSource;
        String detected = state.get().detectedExistingDir();
        state.set(new AssetSyncSnapshot(
                AssetSyncStatus.WORKING, installDir, initialPhase, 0L, 0L, "", detected));
        Thread thread = new Thread(
                () -> executeOperation(op, installDir, importSource), "catalyst-asset-sync");
        thread.setDaemon(true);
        this.workerThread = thread;
        thread.start();
    }

    private void executeOperation(Operation op, Path installDir, Path importSource) {
        try {
            PatchSyncResult result = switch (op) {
                case DOWNLOAD_AND_INSTALL -> backend.downloadAndInstall(installDir, this::onProgress);
                case IMPORT_EXISTING -> backend.importExisting(importSource, installDir, this::onProgress);
                case UPDATE -> backend.updateExisting(installDir, this::onProgress);
            };
            log.info("[ASSETS] Asset setup complete: version={} upToDate={} applied={}",
                    result.serverVersion(), result.upToDate(), result.filesApplied());
            state.set(readySnapshot(installDir));
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.error("[ASSETS] Asset setup failed: {}", message, ex);
            AssetSyncSnapshot prev = state.get();
            state.set(new AssetSyncSnapshot(
                    AssetSyncStatus.FAILED,
                    installDir,
                    "failed",
                    prev.doneBytes(),
                    prev.totalBytes(),
                    message,
                    prev.detectedExistingDir()));
        } finally {
            this.workerThread = null;
        }
    }

    private void onProgress(InstallProgress progress) {
        AssetSyncSnapshot prev = state.get();
        if (prev.status() != AssetSyncStatus.WORKING) {
            return;
        }
        state.set(new AssetSyncSnapshot(
                AssetSyncStatus.WORKING,
                prev.installDir(),
                progress.phase(),
                progress.doneBytes(),
                progress.totalBytes(),
                "",
                prev.detectedExistingDir()));
    }

    private static String detectLutrisInstall() {
        String home = System.getProperty("user.home");
        if (home == null || home.isBlank()) {
            return "";
        }
        Path candidate = Path.of(home, LUTRIS_RELATIVE_PATH);
        if (Files.isRegularFile(candidate.resolve("VTABLE.DAT"))
                && !FfxiBaseInstaller.hasInterruptedInstall(candidate)) {
            return candidate.toString();
        }
        return "";
    }

    private static AssetSyncSnapshot initialSnapshot(Path installDir, String detected) {
        return new AssetSyncSnapshot(AssetSyncStatus.IDLE, installDir, "", 0L, 0L, "", detected);
    }

    private static AssetSyncSnapshot readySnapshot(Path installDir) {
        return new AssetSyncSnapshot(AssetSyncStatus.READY, installDir, "ready", 0L, 0L, "", "");
    }
}

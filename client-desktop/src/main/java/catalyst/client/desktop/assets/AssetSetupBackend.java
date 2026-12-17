package catalyst.client.desktop.assets;

import catalyst.patch.install.FfxiBaseInstaller;
import catalyst.patch.install.InstallProgressListener;
import catalyst.patch.install.SquareEnixCdnDownloader;
import catalyst.patch.sync.PatchOptions;
import catalyst.patch.sync.PatchSyncResult;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Abstraction over {@link FfxiBaseInstaller} for deterministic coordinator unit tests.
 */
public interface AssetSetupBackend {

    boolean isInstalled(Path installDir);

    PatchSyncResult downloadAndInstall(Path installDir, InstallProgressListener listener) throws IOException;

    PatchSyncResult importExisting(Path sourceDir, Path installDir, InstallProgressListener listener) throws IOException;

    PatchSyncResult updateExisting(Path installDir, InstallProgressListener listener) throws IOException;

    static AssetSetupBackend defaultBackend() {
        FfxiBaseInstaller installer = new FfxiBaseInstaller();
        PatchOptions options = PatchOptions.builder().includeFfxiMain(true).workers(4).build();
        return new AssetSetupBackend() {
            @Override
            public boolean isInstalled(Path installDir) {
                return FfxiBaseInstaller.isInstalled(installDir);
            }

            @Override
            public PatchSyncResult downloadAndInstall(Path installDir, InstallProgressListener listener)
                    throws IOException {
                return installer.installFromCdnAndPatch(
                        installDir, SquareEnixCdnDownloader.DEFAULT_CDN_BASE, options, listener);
            }

            @Override
            public PatchSyncResult importExisting(
                    Path sourceDir, Path installDir, InstallProgressListener listener) throws IOException {
                return installer.importExistingAndPatch(sourceDir, installDir, options, listener);
            }

            @Override
            public PatchSyncResult updateExisting(Path installDir, InstallProgressListener listener)
                    throws IOException {
                return installer.updateExisting(installDir, options, listener);
            }
        };
    }
}

package catalyst.patch.install;

import catalyst.patch.protocol.PatchService;
import catalyst.patch.sync.FfxiPatchClient;
import catalyst.patch.sync.PatchOptions;
import catalyst.patch.sync.PatchProgress;
import catalyst.patch.sync.PatchProgressListener;
import catalyst.patch.sync.PatchStampStore;
import catalyst.patch.sync.PatchSyncResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * End-to-end base game data installer (Square Enix CDN / local RAR5+MSI / existing folder)
 * combined with full PlayOnline POLP patching.
 */
public final class FfxiBaseInstaller {

  public static final String INSTALLING_MARKER = ".catalyst-installing";
  static final String PACKAGE_DIR = "FFXIFullSetup_US";
  static final String FFXI_MSI = "FINAL_FANTASY_XI/FINAL_FANTASY_XI.msi";

  private final FfxiPatchClient patchClient;

  public FfxiBaseInstaller() {
    this(new FfxiPatchClient());
  }

  FfxiBaseInstaller(FfxiPatchClient patchClient) {
    this.patchClient = patchClient;
  }

  public static boolean isInstalled(Path installDir) {
    if (!Files.isDirectory(installDir) || hasInterruptedInstall(installDir)) {
      return false;
    }
    if (!ExistingInstallImporter.hasVtableAndDll(installDir)) {
      return false;
    }
    try {
      return PatchStampStore.readAppliedVersion(installDir, PatchService.GAME).isPresent();
    } catch (IOException ex) {
      return false;
    }
  }

  public static boolean hasInterruptedInstall(Path installDir) {
    return Files.isRegularFile(installDir.resolve(INSTALLING_MARKER))
        || Files.isDirectory(installDir.resolve(".download"));
  }

  public PatchSyncResult installFromCdnAndPatch(
      Path installDir, InstallProgressListener listener) throws IOException {
    return installFromCdnAndPatch(
        installDir,
        SquareEnixCdnDownloader.DEFAULT_CDN_BASE,
        defaultPatchOptions(),
        listener);
  }

  public PatchSyncResult installFromCdnAndPatch(
      Path installDir,
      String cdnBaseUrl,
      PatchOptions patchOptions,
      InstallProgressListener listener)
      throws IOException {
    Files.createDirectories(installDir);
    Files.writeString(installDir.resolve(INSTALLING_MARKER), "");

    Path downloadDir = installDir.resolve(".download");
    Path part1 = SquareEnixCdnDownloader.downloadAllVolumes(
        downloadDir, cdnBaseUrl, SquareEnixCdnDownloader.ESTIMATED_TOTAL_BYTES, listener);

    boolean alreadyUnpacked = ExistingInstallImporter.hasVtableAndDll(installDir)
        && !Files.isRegularFile(downloadDir.resolve(SquareEnixCdnDownloader.volumeFileName(1)));
    if (!alreadyUnpacked) {
      installFromLocalArchive(part1, installDir, true, false, listener);
    }

    PatchSyncResult result = runFullPatch(installDir, patchOptions, listener);
    listener.onProgress(new InstallProgress("Cleaning up", 0L, 0L));
    InstallFileOps.deleteRecursivelyQuietly(downloadDir);
    InstallFileOps.deleteRecursivelyQuietly(installDir.resolve(".staging"));
    Files.deleteIfExists(installDir.resolve(INSTALLING_MARKER));
    return result;
  }

  public void installFromLocalArchive(
      Path source,
      Path installDir,
      boolean verifyMd5,
      boolean keepStaging,
      InstallProgressListener listener)
      throws IOException {
    Files.createDirectories(installDir);
    Optional<Path> existingRoot = findPackageRoot(source);
    Path stagingDir = installDir.resolve(".staging");
    boolean unpacked;
    Path packageRoot;
    if (existingRoot.isPresent()) {
      unpacked = false;
      packageRoot = existingRoot.get();
    } else if (Files.isRegularFile(source)) {
      String gamePrefix = PACKAGE_DIR + "/FINAL_FANTASY_XI/";
      Rar5VolumeExtractor.extractPackage(
          source, stagingDir, entry -> entry.startsWith(gamePrefix), listener);
      packageRoot = stagingDir.resolve(PACKAGE_DIR);
      if (!Files.isRegularFile(packageRoot.resolve(FFXI_MSI))) {
        throw new IOException("RAR5 archive did not contain " + FFXI_MSI);
      }
      unpacked = true;
    } else {
      throw new IOException(source + " is neither a setup archive nor an extracted package dir");
    }

    MsiCabUnpacker.unpack(packageRoot, installDir, verifyMd5, listener);
    if (unpacked && !keepStaging) {
      InstallFileOps.deleteRecursivelyQuietly(stagingDir);
    }
  }

  public PatchSyncResult importExistingAndPatch(
      Path existingDir,
      Path installDir,
      PatchOptions patchOptions,
      InstallProgressListener listener)
      throws IOException {
    Path resolvedSource = ExistingInstallImporter.resolveGameFolder(existingDir);
    Files.createDirectories(installDir);
    Path normSource = resolvedSource.toAbsolutePath().normalize();
    Path normDest = installDir.toAbsolutePath().normalize();
    if (!normSource.equals(normDest)) {
      Files.writeString(installDir.resolve(INSTALLING_MARKER), "");
      ExistingInstallImporter.copyGameFiles(normSource, normDest, listener);
    }
    PatchSyncResult result = runFullPatch(installDir, patchOptions, listener);
    Files.deleteIfExists(installDir.resolve(INSTALLING_MARKER));
    return result;
  }

  public PatchSyncResult updateExisting(
      Path installDir, PatchOptions patchOptions, InstallProgressListener listener)
      throws IOException {
    return runFullPatch(installDir, patchOptions, listener);
  }

  private PatchSyncResult runFullPatch(
      Path installDir, PatchOptions baseOptions, InstallProgressListener listener)
      throws IOException {
    listener.onProgress(new InstallProgress("Checking for game updates", 0L, 0L));
    PatchOptions opts = withIncludeFfxiMain(baseOptions);
    PatchProgressListener adapter = progress -> listener.onProgress(toInstallProgress(progress));
    return patchClient.sync(installDir, opts, adapter);
  }

  private static InstallProgress toInstallProgress(PatchProgress p) {
    String phase = "Updating game files (" + p.completedFiles() + " of " + p.totalFiles() + ")";
    return new InstallProgress(phase, p.downloadedBytes(), p.totalBytes());
  }

  private static Optional<Path> findPackageRoot(Path source) {
    if (!Files.isDirectory(source)) {
      return Optional.empty();
    }
    if (Files.isRegularFile(source.resolve(FFXI_MSI))) {
      return Optional.of(source);
    }
    if (Files.isRegularFile(source.resolve("FINAL_FANTASY_XI.msi")) && source.getParent() != null) {
      return Optional.of(source.getParent());
    }
    Path nested = source.resolve(PACKAGE_DIR);
    if (Files.isRegularFile(nested.resolve(FFXI_MSI))) {
      return Optional.of(nested);
    }
    return Optional.empty();
  }

  private static PatchOptions defaultPatchOptions() {
    return PatchOptions.builder().includeFfxiMain(true).build();
  }

  private static PatchOptions withIncludeFfxiMain(PatchOptions base) {
    if (base.includeFfxiMain()) {
      return base;
    }
    return new PatchOptions(
        base.service(),
        base.workers(),
        base.socketTimeout(),
        base.includeCodeFiles(),
        true,
        base.forceFullScan(),
        base.pathFilter(),
        base.filtered(),
        base.writePatchVer());
  }
}

package catalyst.patch.sync;

import catalyst.patch.codec.DirectPayloadDecoder;
import catalyst.patch.codec.FileSignature;
import catalyst.patch.codec.PatchCodecException;
import catalyst.patch.manifest.ManifestEntry;
import catalyst.patch.manifest.ManifestParser;
import catalyst.patch.manifest.ManifestVersion;
import catalyst.patch.manifest.PatchPathValidator;
import catalyst.patch.protocol.PatchSession;
import catalyst.patch.protocol.ServerVersion;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Primary facade for checking PlayOnline patch versions, planning updates,
 * syncing FFXI DAT assets, and fetching individual manifest files.
 */
public final class FfxiPatchClient {

  public ServerVersion checkVersion(Path installDir, PatchOptions options) throws IOException {
    String applied = PatchStampStore.readAppliedVersion(installDir, options.service()).orElse("");
    try (PatchSession session = new PatchSession(options.service(), options.socketTimeout())) {
      return session.checkVersion(applied);
    }
  }

  public PatchPlan plan(Path installDir, PatchOptions options) throws IOException {
    String applied = PatchStampStore.readAppliedVersion(installDir, options.service()).orElse("");
    try (PatchSession session = new PatchSession(options.service(), options.socketTimeout())) {
      ServerVersion version = session.checkVersion(applied);
      String manifestText = session.fetchManifest();
      List<ManifestEntry> entries = ManifestParser.parse(manifestText, options.service().platform());
      return PatchPlanner.plan(installDir, version.version(), version.downloadHost(), entries, options);
    }
  }

  public PatchSyncResult apply(
      Path installDir,
      PatchPlan plan,
      PatchOptions options,
      PatchProgressListener listener)
      throws IOException {
    return PatchApplier.apply(installDir, plan, options, listener);
  }

  public PatchSyncResult sync(
      Path installDir, PatchOptions options, PatchProgressListener listener) throws IOException {
    String applied = PatchStampStore.readAppliedVersion(installDir, options.service()).orElse("");
    ServerVersion version;
    String manifestText;
    try (PatchSession session = new PatchSession(options.service(), options.socketTimeout())) {
      version = session.checkVersion(applied);
      if (!options.forceFullScan() && !options.filtered() && version.isUpToDate(applied)) {
        return new PatchSyncResult(version.version(), true, 0, 0, 0L);
      }
      manifestText = session.fetchManifest();
    }
    List<ManifestEntry> entries = ManifestParser.parse(manifestText, options.service().platform());
    PatchPlan plan = PatchPlanner.plan(
        installDir, version.version(), version.downloadHost(), entries, options);
    PatchSyncResult result = PatchApplier.apply(installDir, plan, options, listener);
    if (!options.filtered()) {
      PatchStampStore.writeAppliedVersion(
          installDir, version.version(), options.service(), options.writePatchVer());
    }
    return result;
  }

  public Path fetchOne(Path installDir, String relativePath, PatchOptions options)
      throws IOException {
    String validated = PatchPathValidator.validateRelativePath(relativePath);
    Path target = PatchPathValidator.resolveSafeTarget(installDir, validated);
    try (PatchSession control = new PatchSession(options.service(), options.socketTimeout())) {
      ServerVersion version = control.checkVersion("");
      String manifestText = control.fetchManifest();
      List<ManifestEntry> entries = ManifestParser.parse(manifestText, options.service().platform());
      ManifestEntry entry = findEntry(entries, validated)
          .orElseThrow(() -> new PatchCodecException("File not found in manifest: " + validated));
      byte[] decoded = downloadSingle(control, version, options, entry.current(), validated);
      PatchFileOps.writeAtomically(target, decoded);
      return target;
    }
  }

  private static byte[] downloadSingle(
      PatchSession controlSession,
      ServerVersion version,
      PatchOptions options,
      ManifestVersion current,
      String relPath)
      throws IOException {
    String host = version.downloadHost();
    boolean sameEndpoint = host.isBlank() || host.equals(options.service().host());
    byte[] payload;
    if (sameEndpoint) {
      payload = controlSession.fetchFile(current.directPath(), current.directSize());
    } else {
      try (PatchSession dlSession = PatchSession.openWithFallback(
          options.service(), host, options.socketTimeout())) {
        payload = dlSession.fetchFile(current.directPath(), current.directSize());
      }
    }
    byte[] decoded = DirectPayloadDecoder.decode(payload);
    FileSignature sig = FileSignature.of(decoded);
    if (!sig.equals(current.signature())) {
      throw new PatchCodecException("Signature mismatch for " + relPath + ": " + sig);
    }
    return decoded;
  }

  private static Optional<ManifestEntry> findEntry(List<ManifestEntry> entries, String relPath) {
    for (ManifestEntry entry : entries) {
      if (entry.relativePath().equals(relPath)) {
        return Optional.of(entry);
      }
    }
    for (ManifestEntry entry : entries) {
      if (entry.relativePath().equalsIgnoreCase(relPath)) {
        return Optional.of(entry);
      }
    }
    return Optional.empty();
  }
}

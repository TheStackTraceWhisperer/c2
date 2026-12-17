package catalyst.patch.sync;

import catalyst.patch.codec.PatchVerCodec;
import catalyst.patch.protocol.PatchService;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Reads and persists the applied PlayOnline version stamp inside the install directory.
 */
public final class PatchStampStore {

  public static final String CATALYST_VERSION_FILE = ".catalyst-patch-version";
  public static final String RETAIL_PATCH_VER_FILE = "patch.ver";

  private PatchStampStore() {}

  public static Optional<String> readAppliedVersion(Path installDir, PatchService service)
      throws IOException {
    return readAppliedVersion(installDir, service, null);
  }

  public static Optional<String> readAppliedVersion(
      Path installDir, PatchService service, @Nullable String registryValue) throws IOException {
    Path stampFile = installDir.resolve(CATALYST_VERSION_FILE);
    if (Files.isRegularFile(stampFile)) {
      String value = Files.readString(stampFile, StandardCharsets.UTF_8).trim();
      if (!value.isEmpty()) {
        return Optional.of(value);
      }
    }
    Path patchVerFile = installDir.resolve(RETAIL_PATCH_VER_FILE);
    if (Files.isRegularFile(patchVerFile)) {
      byte[] coded = Files.readAllBytes(patchVerFile);
      return PatchVerCodec.decode(coded, service.titleId(), registryValue);
    }
    return Optional.empty();
  }

  public static void writeAppliedVersion(
      Path installDir, String version, PatchService service, boolean writePatchVer)
      throws IOException {
    Files.createDirectories(installDir);
    PatchFileOps.writeAtomically(
        installDir.resolve(CATALYST_VERSION_FILE),
        (version + "\n").getBytes(StandardCharsets.UTF_8));
    if (writePatchVer) {
      byte[] coded = PatchVerCodec.encode(version, service.titleId());
      PatchFileOps.writeAtomically(installDir.resolve(RETAIL_PATCH_VER_FILE), coded);
    }
  }

  public static void clearAppliedVersion(Path installDir) throws IOException {
    Files.deleteIfExists(installDir.resolve(CATALYST_VERSION_FILE));
    Files.deleteIfExists(installDir.resolve(RETAIL_PATCH_VER_FILE));
  }
}

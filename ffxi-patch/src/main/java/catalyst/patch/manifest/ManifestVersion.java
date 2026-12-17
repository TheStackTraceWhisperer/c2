package catalyst.patch.manifest;

import catalyst.patch.codec.FileSignature;
import org.jspecify.annotations.Nullable;

/**
 * One version step of a manifest entry, supporting direct download and optional {@code .olc} delta.
 */
public record ManifestVersion(
    String stamp,
    FileSignature signature,
    String directPath,
    long directSize,
    @Nullable String deltaPath,
    long deltaSize) {

  public boolean hasDelta() {
    return deltaPath != null;
  }
}

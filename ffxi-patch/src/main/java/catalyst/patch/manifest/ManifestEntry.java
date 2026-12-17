package catalyst.patch.manifest;

import java.util.List;

/**
 * Manifest entry for a single file path and its historical versions (oldest first, current last).
 */
public record ManifestEntry(
    String relativePath,
    ManifestAttr attribute,
    List<ManifestVersion> versions) {

  public ManifestEntry {
    if (versions.isEmpty()) {
      throw new IllegalArgumentException("Manifest entry must have at least one version: " + relativePath);
    }
    versions = List.copyOf(versions);
  }

  public ManifestVersion current() {
    return versions.getLast();
  }
}

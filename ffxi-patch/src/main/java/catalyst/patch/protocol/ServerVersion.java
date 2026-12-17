package catalyst.patch.protocol;

import org.jspecify.annotations.Nullable;

/**
 * Response from a POLP {@code VERSION} check against the patch server.
 */
public record ServerVersion(
    long released,
    int flags,
    String label,
    String downloadHost,
    String viewerNumber,
    String version) {

  public boolean isUnknown() {
    return "unknown".equals(label);
  }

  public boolean isUpToDate(@Nullable String appliedVersion) {
    return VersionOrdering.isUpToDate(version, appliedVersion);
  }
}

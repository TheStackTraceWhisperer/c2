package catalyst.patch.sync;

import catalyst.patch.manifest.ManifestEntry;
import catalyst.patch.manifest.ManifestVersion;

import java.util.List;

/**
 * Per-file sync plan item.
 */
public record PatchPlanItem(
    ManifestEntry entry,
    PatchAction action,
    List<ManifestVersion> deltaChain,
    long downloadBytes) {

  public PatchPlanItem {
    deltaChain = List.copyOf(deltaChain);
  }
}

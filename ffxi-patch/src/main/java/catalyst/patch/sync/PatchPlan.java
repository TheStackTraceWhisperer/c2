package catalyst.patch.sync;

import java.util.List;

/**
 * Immutable sync plan computed from a PlayOnline manifest and local file signatures.
 */
public record PatchPlan(
    String serverVersion,
    String downloadHost,
    int totalManifestEntries,
    int skippedEntries,
    List<PatchPlanItem> items) {

  public PatchPlan {
    items = List.copyOf(items);
  }

  public long totalDownloadBytes() {
    long total = 0L;
    for (PatchPlanItem item : items) {
      total += item.downloadBytes();
    }
    return total;
  }

  public List<PatchPlanItem> workItems() {
    return items.stream()
        .filter(item -> item.action() == PatchAction.DIRECT || item.action() == PatchAction.DELTA)
        .toList();
  }

  public List<PatchPlanItem> applyItems() {
    return items.stream()
        .filter(item -> item.action() != PatchAction.UP_TO_DATE)
        .toList();
  }
}

package catalyst.patch.sync;

/**
 * Listener invoked on patch progress updates.
 */
@FunctionalInterface
public interface PatchProgressListener {

  PatchProgressListener NOOP = progress -> {};

  void onProgress(PatchProgress progress);
}

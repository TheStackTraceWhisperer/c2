package catalyst.patch.sync;

/**
 * Summary returned after executing a patch sync run.
 */
public record PatchSyncResult(
    String serverVersion,
    boolean upToDate,
    int filesApplied,
    int filesSkipped,
    long bytesDownloaded) {}

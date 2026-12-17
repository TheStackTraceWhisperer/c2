package catalyst.patch.sync;

/**
 * Progress snapshot emitted during patch planning, downloading, and staging.
 */
public record PatchProgress(
    String phase,
    String currentFile,
    int completedFiles,
    int totalFiles,
    long downloadedBytes,
    long totalBytes) {}

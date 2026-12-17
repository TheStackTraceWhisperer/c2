package catalyst.patch.install;

/**
 * Progress snapshot reported during base download, RAR5/CAB unpacking, or existing-install import.
 */
public record InstallProgress(String phase, long doneBytes, long totalBytes) {

  public float fraction() {
    if (totalBytes <= 0L) {
      return 0.0f;
    }
    return Math.min(1.0f, (float) doneBytes / (float) totalBytes);
  }
}

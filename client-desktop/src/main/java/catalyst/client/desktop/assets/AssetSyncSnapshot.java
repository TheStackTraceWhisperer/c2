package catalyst.client.desktop.assets;

import java.nio.file.Path;

/**
 * Immutable snapshot of startup FFXI installation and update state for UI rendering.
 */
public record AssetSyncSnapshot(
        AssetSyncStatus status,
        Path installDir,
        String phase,
        long doneBytes,
        long totalBytes,
        String errorMessage,
        String detectedExistingDir
) {
    public float progressFraction() {
        if (totalBytes <= 0L) {
            return 0.0f;
        }
        return Math.min(1.0f, (float) doneBytes / (float) totalBytes);
    }
}

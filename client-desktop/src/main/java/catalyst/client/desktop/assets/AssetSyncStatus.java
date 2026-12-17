package catalyst.client.desktop.assets;

/**
 * Startup asset setup and synchronization lifecycle status.
 */
public enum AssetSyncStatus {
    IDLE,
    AWAITING_SETUP,
    WORKING,
    READY,
    FAILED
}

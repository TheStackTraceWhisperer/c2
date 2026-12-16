package catalyst.client.sdk.session;

import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.world.ZoneTransferNotification;

/**
 * Tracks active zone-transfer state and commits deferred client state updates when a fade swap lands.
 */
public final class ClientZoneTransitions {

    private final ClientState clientState;
    private volatile boolean transitionInProgress = false;
    private volatile int expectedZoneId = 0;

    ClientZoneTransitions(ClientState clientState) {
        this.clientState = clientState;
    }

    public boolean isTransitionInProgress() {
        return transitionInProgress;
    }

    public int getExpectedZoneId() {
        return expectedZoneId;
    }

    public void begin(int targetZoneId) {
        this.transitionInProgress = true;
        this.expectedZoneId = targetZoneId;
    }

    public void cancel() {
        this.transitionInProgress = false;
    }

    public void reset() {
        this.transitionInProgress = false;
        this.expectedZoneId = 0;
    }

    void markBoundZone(int zoneId) {
        this.transitionInProgress = false;
        this.expectedZoneId = zoneId;
    }

    public void commit(ZoneTransferNotification transfer) {
        if (transfer == null) {
            this.transitionInProgress = false;
            return;
        }
        clientState.setCurrentZoneId(transfer.targetZoneId());
        clientState.updatePosition(
                transfer.spawnX(), transfer.spawnY(), transfer.spawnZ(),
                transfer.spawnYaw(), transfer.spawnPitch(), 0L
        );
        clientState.clearRemoteEntities();
        this.expectedZoneId = transfer.targetZoneId();
        this.transitionInProgress = false;
    }
}

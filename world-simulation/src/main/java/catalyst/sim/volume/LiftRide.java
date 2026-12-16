package catalyst.sim.volume;

/**
 * Result of standing inside an active elevator/lift shaft volume.
 */
public record LiftRide(String liftId, float floorY, byte surfaceType) {
}

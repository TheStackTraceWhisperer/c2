package catalyst.server.zone.collision;

/**
 * Splits horizontal (XZ) movement anti-cheat limits from vertical (Y) physics limits
 * in native FFXI coordinates ({@code -Y = Up, +Y = Down}) so legitimate 10m-80m+ free-falls
 * never rubberband mid-air while horizontal speed hacks and upward fly hacks are caught.
 */
public final class ZoneMovementValidator {

    public static final float MAX_SPEED_UNITS_PER_SEC = 25.0f;
    public static final float MAX_DISTANCE_PER_TICK = 2.5f;

    /** Maximum legitimate upward speed (m/s, in -Y direction) covering jump impulse and ramp climbs. */
    public static final float MAX_UPWARD_SPEED_UNITS_PER_SEC = 15.0f;
    /** Maximum legitimate downward free-fall speed (m/s, in +Y direction) above client 50 m/s terminal velocity. */
    public static final float MAX_TERMINAL_FALL_SPEED_UNITS_PER_SEC = 55.0f;
    /** Maximum single-tick upward displacement (meters) before reconciling as a vertical fly/teleport hack. */
    public static final float MAX_UPWARD_DISTANCE_PER_TICK = 2.5f;
    /** Multiplier matching the 2x tick tolerance applied to horizontal displacement. */
    public static final float FALL_DISPLACEMENT_TOLERANCE_MULTIPLIER = 2.0f;
    private static final float DEFAULT_TICK_DT_SEC = 0.05f;

    private ZoneMovementValidator() {}

    public record ClampedVelocity(float vx, float vy, float vz) {}

    public record DisplacementValidationResult(
            boolean allowed,
            double horizontalDistance,
            double verticalDeltaY,
            String reason
    ) {}

    /**
     * Clamps horizontal (XZ) velocity independently of vertical (Y) velocity so falling at
     * terminal velocity never throttles horizontal movement and vice versa.
     */
    public static ClampedVelocity clampVelocity(float vx, float vy, float vz) {
        float safeVx = Float.isFinite(vx) ? vx : 0.0f;
        float safeVy = Float.isFinite(vy) ? vy : 0.0f;
        float safeVz = Float.isFinite(vz) ? vz : 0.0f;

        double horizSpeed = Math.hypot(safeVx, safeVz);
        if (horizSpeed > MAX_SPEED_UNITS_PER_SEC) {
            double scale = MAX_SPEED_UNITS_PER_SEC / horizSpeed;
            safeVx = (float) (safeVx * scale);
            safeVz = (float) (safeVz * scale);
        }

        // Native FFXI: -Y = Up (capped at -MAX_UPWARD_SPEED), +Y = Down (capped at +MAX_TERMINAL_FALL_SPEED)
        if (safeVy < -MAX_UPWARD_SPEED_UNITS_PER_SEC) {
            safeVy = -MAX_UPWARD_SPEED_UNITS_PER_SEC;
        } else if (safeVy > MAX_TERMINAL_FALL_SPEED_UNITS_PER_SEC) {
            safeVy = MAX_TERMINAL_FALL_SPEED_UNITS_PER_SEC;
        }

        return new ClampedVelocity(safeVx, safeVy, safeVz);
    }

    /**
     * Validates a candidate movement step by enforcing horizontal XZ distance per tick separately
     * from upward jump/fly caps and downward terminal fall velocity limits.
     *
     * @param startX authoritative start X
     * @param startY authoritative start Y (native FFXI: -Y = Up, +Y = Down)
     * @param startZ authoritative start Z
     * @param targetX candidate target X
     * @param targetY candidate target Y
     * @param targetZ candidate target Z
     * @param accumulatedHorizontalDisplacement horizontal XZ distance already accepted in this tick
     * @param dtSeconds tick duration in seconds (e.g. 0.05f for 20 Hz)
     */
    public static DisplacementValidationResult validateDisplacement(
            float startX, float startY, float startZ,
            float targetX, float targetY, float targetZ,
            double accumulatedHorizontalDisplacement,
            float dtSeconds
    ) {
        if (!Float.isFinite(startX) || !Float.isFinite(startY) || !Float.isFinite(startZ)
                || !Float.isFinite(targetX) || !Float.isFinite(targetY) || !Float.isFinite(targetZ)
                || !Double.isFinite(accumulatedHorizontalDisplacement) || !Float.isFinite(dtSeconds)) {
            return new DisplacementValidationResult(false, 0.0, 0.0, "NON_FINITE_COORDINATES");
        }

        double horizDist = horizontalDistance(startX, startZ, targetX, targetZ);
        double dy = (double) targetY - startY;

        if (accumulatedHorizontalDisplacement + horizDist > MAX_DISTANCE_PER_TICK) {
            return new DisplacementValidationResult(false, horizDist, dy, "EXCEEDED_MAX_HORIZONTAL_DISTANCE");
        }

        double effectiveDt = dtSeconds > 0.0f ? dtSeconds : DEFAULT_TICK_DT_SEC;
        if (dy < 0.0) {
            // Upward displacement (-Y = Up)
            double upwardGain = -dy;
            double maxUpward = Math.max(MAX_UPWARD_DISTANCE_PER_TICK,
                    MAX_UPWARD_SPEED_UNITS_PER_SEC * effectiveDt * FALL_DISPLACEMENT_TOLERANCE_MULTIPLIER);
            if (upwardGain > maxUpward) {
                return new DisplacementValidationResult(false, horizDist, dy, "EXCEEDED_MAX_UPWARD_DISPLACEMENT");
            }
        } else if (dy > 0.0) {
            // Downward free-fall displacement (+Y = Down)
            double maxDownward = MAX_TERMINAL_FALL_SPEED_UNITS_PER_SEC * effectiveDt * FALL_DISPLACEMENT_TOLERANCE_MULTIPLIER;
            if (dy > maxDownward) {
                return new DisplacementValidationResult(false, horizDist, dy, "EXCEEDED_MAX_DOWNWARD_DISPLACEMENT");
            }
        }

        return new DisplacementValidationResult(true, horizDist, dy, null);
    }

    /**
     * Computes horizontal XZ displacement between two positions for tick-budget accounting.
     */
    public static double horizontalDistance(float x0, float z0, float x1, float z1) {
        return Math.hypot((double) x1 - x0, (double) z1 - z0);
    }
}

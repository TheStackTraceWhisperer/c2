package catalyst.client.sdk.prediction;

import catalyst.sim.movement.StrafeDirection;

/**
 * Manages player movement modes: walk/run toggle and analog speed tiers, autorun,
 * strafe-lock with 45-degree diagonal hysteresis, 1P tank movement, and lock-on circle-strafing.
 */
public final class MovementModeController {

    public static final float WALK_SPEED_SCALE = 1.0f / 3.0f;
    public static final float BACKPEDAL_SPEED_SCALE = 1.0f / 3.0f;
    public static final float STRAFE_SPEED_SCALE = 0.75f;
    public static final float ANALOG_RUN_THRESHOLD = 0.9f;
    public static final float STRAFE_HYSTERESIS = 0.025f;
    public static final float TANK_TURN_RATE_DEG_PER_SEC = 120.0f;

    public record ResolvedMove(
            float dirX,
            float dirZ,
            float speedScale,
            float targetYaw,
            StrafeDirection strafeDirection,
            boolean walking,
            boolean moving
    ) {
        public static ResolvedMove idle(float yaw) {
            return new ResolvedMove(0.0f, 0.0f, 0.0f, yaw, StrafeDirection.NONE, false, false);
        }
    }

    private boolean walkMode = false;
    private boolean autorun = false;
    private boolean prevWalkKeyDown = false;
    private boolean prevAutorunKeyDown = false;
    private StrafeDirection lastStrafeDirection = StrafeDirection.NONE;

    public boolean isWalkMode() {
        return walkMode;
    }

    public void setWalkMode(boolean walkMode) {
        this.walkMode = walkMode;
    }

    public void toggleWalk() {
        this.walkMode = !this.walkMode;
    }

    public boolean isAutorun() {
        return autorun;
    }

    public void setAutorun(boolean autorun) {
        this.autorun = autorun;
    }

    public void toggleAutorun() {
        this.autorun = !this.autorun;
    }

    public void cancelAutorun() {
        this.autorun = false;
    }

    public void resetForZoneTransition() {
        this.autorun = false;
        this.prevWalkKeyDown = false;
        this.prevAutorunKeyDown = false;
        this.lastStrafeDirection = StrafeDirection.NONE;
    }

    /**
     * Edge-detects walk (Z / Numpad /) and autorun (R / Numpad 7 / LB) toggle inputs.
     */
    public void pollToggles(boolean walkKeyDown, boolean autorunKeyDown) {
        if (walkKeyDown && !prevWalkKeyDown) {
            toggleWalk();
        }
        if (autorunKeyDown && !prevAutorunKeyDown) {
            toggleAutorun();
        }
        prevWalkKeyDown = walkKeyDown;
        prevAutorunKeyDown = autorunKeyDown;
    }

    /**
     * Resolves movement direction, speed scale, facing yaw, and {@link StrafeDirection}
     * for 3P, 1P tank, or lock-on circle-strafe modes.
     */
    public ResolvedMove resolveMove(
            float rawForward,
            float rawStrafe,
            boolean strafing,
            boolean firstPerson,
            boolean lockedOn,
            float playerX,
            float playerZ,
            float targetX,
            float targetZ,
            float cameraYaw,
            float currentYaw,
            float dt
    ) {
        float fwd = applyAutorun(rawForward);
        if (firstPerson) {
            return tankMove(fwd, rawStrafe, currentYaw, dt);
        }
        if (lockedOn) {
            return circleStrafeAroundTarget(fwd, rawStrafe, playerX, playerZ, targetX, targetZ);
        }
        return thirdPersonMove(fwd, rawStrafe, strafing, cameraYaw, currentYaw);
    }

    /**
     * First-person tank movement: forward/back translates along facing, strafe rotates facing.
     */
    public ResolvedMove tankMove(float forward, float strafe, float currentYaw, float dt) {
        float safeDt = (Float.isFinite(dt) && dt > 0.0f) ? dt : 0.0f;
        float nextYaw = normalizeYaw(currentYaw + strafe * TANK_TURN_RATE_DEG_PER_SEC * safeDt);
        float clampedFwd = Math.clamp(forward, -1.0f, 1.0f);
        if (Math.abs(clampedFwd) <= 1e-4f) {
            lastStrafeDirection = StrafeDirection.NONE;
            return new ResolvedMove(0.0f, 0.0f, 0.0f, nextYaw, StrafeDirection.NONE, walkMode, false);
        }
        double rad = Math.toRadians(nextYaw);
        float sign = clampedFwd >= 0.0f ? 1.0f : -1.0f;
        float dirX = (float) Math.sin(rad) * sign;
        float dirZ = (float) Math.cos(rad) * sign;
        StrafeDirection dir = clampedFwd >= 0.0f ? StrafeDirection.FORWARD : StrafeDirection.BACK;
        lastStrafeDirection = dir;
        float scale = resolveSpeedScale(Math.abs(clampedFwd), dir, true);
        return new ResolvedMove(dirX, dirZ, scale, nextYaw, dir, isWalkingScale(scale), true);
    }

    /**
     * Lock-on circle-strafing around {@code (targetX, targetZ)}, keeping actor facing locked on target.
     */
    public ResolvedMove circleStrafeAroundTarget(
            float forward,
            float strafe,
            float playerX,
            float playerZ,
            float targetX,
            float targetZ
    ) {
        float toTargetX = targetX - playerX;
        float toTargetZ = targetZ - playerZ;
        float distSq = toTargetX * toTargetX + toTargetZ * toTargetZ;
        if (distSq <= 1e-6f) {
            return thirdPersonMove(forward, strafe, true, 0.0f, 0.0f);
        }
        float targetYaw = normalizeYaw((float) Math.toDegrees(Math.atan2(toTargetX, toTargetZ)));
        return thirdPersonMove(forward, strafe, true, targetYaw, targetYaw);
    }

    public StrafeDirection classifyStrafeDirection(float forward, float strafe, boolean strafing) {
        if (!strafing || Math.hypot(forward, strafe) <= 1e-4f) {
            lastStrafeDirection = StrafeDirection.NONE;
            return StrafeDirection.NONE;
        }
        float absFwd = Math.abs(forward);
        float absStrafe = Math.abs(strafe);
        boolean preferForwardBack = chooseForwardBackAxis(absFwd, absStrafe);
        StrafeDirection next = preferForwardBack
                ? (forward >= 0.0f ? StrafeDirection.FORWARD : StrafeDirection.BACK)
                : (strafe >= 0.0f ? StrafeDirection.RIGHT : StrafeDirection.LEFT);
        lastStrafeDirection = next;
        return next;
    }

    public float resolveSpeedScale(float inputMagnitude, StrafeDirection strafeDir, boolean strafing) {
        if (inputMagnitude <= 1e-4f) {
            return 0.0f;
        }
        float scale = (walkMode || inputMagnitude <= ANALOG_RUN_THRESHOLD) ? WALK_SPEED_SCALE : 1.0f;
        if (strafing) {
            if (strafeDir == StrafeDirection.BACK) {
                scale = Math.min(scale, BACKPEDAL_SPEED_SCALE);
            } else if (strafeDir == StrafeDirection.LEFT || strafeDir == StrafeDirection.RIGHT) {
                scale = Math.min(scale, STRAFE_SPEED_SCALE);
            }
        }
        return scale;
    }

    private ResolvedMove thirdPersonMove(
            float forward,
            float strafe,
            boolean strafing,
            float cameraYaw,
            float currentYaw
    ) {
        float mag = (float) Math.hypot(forward, strafe);
        float clampedFwd = mag > 1.0f ? forward / mag : forward;
        float clampedStrafe = mag > 1.0f ? strafe / mag : strafe;
        float clampedMag = Math.min(1.0f, mag);

        if (clampedMag <= 1e-4f) {
            lastStrafeDirection = StrafeDirection.NONE;
            float idleYaw = strafing ? normalizeYaw(cameraYaw) : currentYaw;
            return ResolvedMove.idle(idleYaw);
        }

        double camRad = Math.toRadians(cameraYaw);
        float dirX = (float) (Math.sin(camRad) * clampedFwd + Math.cos(camRad) * clampedStrafe);
        float dirZ = (float) (Math.cos(camRad) * clampedFwd - Math.sin(camRad) * clampedStrafe);
        float len = (float) Math.hypot(dirX, dirZ);
        if (len <= 1e-6f) {
            return ResolvedMove.idle(strafing ? normalizeYaw(cameraYaw) : currentYaw);
        }
        dirX /= len;
        dirZ /= len;

        StrafeDirection strafeDir = classifyStrafeDirection(clampedFwd, clampedStrafe, strafing);
        float scale = resolveSpeedScale(clampedMag, strafeDir, strafing);
        float yaw = strafing
                ? normalizeYaw(cameraYaw)
                : normalizeYaw((float) Math.toDegrees(Math.atan2(dirX, dirZ)));
        return new ResolvedMove(dirX, dirZ, scale, yaw, strafeDir, isWalkingScale(scale), true);
    }

    private float applyAutorun(float rawForward) {
        if (rawForward < -0.1f) {
            cancelAutorun();
            return rawForward;
        }
        if (autorun && Math.abs(rawForward) <= 1e-4f) {
            return 1.0f;
        }
        return rawForward;
    }

    private boolean chooseForwardBackAxis(float absFwd, float absStrafe) {
        if (lastStrafeDirection == StrafeDirection.FORWARD || lastStrafeDirection == StrafeDirection.BACK) {
            return absStrafe <= absFwd + STRAFE_HYSTERESIS;
        }
        if (lastStrafeDirection == StrafeDirection.LEFT || lastStrafeDirection == StrafeDirection.RIGHT) {
            return absFwd > absStrafe + STRAFE_HYSTERESIS;
        }
        return absFwd >= absStrafe;
    }

    private static boolean isWalkingScale(float scale) {
        return scale > 0.0f && scale <= WALK_SPEED_SCALE + 1e-4f;
    }

    private static float normalizeYaw(float degrees) {
        if (!Float.isFinite(degrees)) {
            return 0.0f;
        }
        float norm = degrees % 360.0f;
        return norm < 0.0f ? norm + 360.0f : norm;
    }
}

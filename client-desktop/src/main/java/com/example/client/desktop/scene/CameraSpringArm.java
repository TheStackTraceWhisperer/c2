package com.example.client.desktop.scene;

import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.joml.Vector3f;

/**
 * Third-person camera spring-arm solver implementing damped focus tracking, distance spring
 * with rear-wall guard, optional auto-chase cam, uphill height memory, and swept sphere-cast
 * occlusion delegation via {@link CameraOcclusionResolver}.
 */
public final class CameraSpringArm {

    public static final float FOCUS_DAMP_PER_TICK = 0.25f;
    public static final float REST_NEAR = 3.0f;
    public static final float REST_FAR = 6.0f;
    public static final float SPRING_OUT_RATE = 0.125f;
    public static final float REEL_IN_RATE = 0.012f;
    public static final float WALL_GAP = 0.5f;
    public static final float SPHERE_RADIUS = 0.17f;
    public static final float SIDE_BAR_HALF_WIDTH = 0.17f;
    public static final float CLEARANCE_MARGIN = 0.25f;
    public static final float TELEPORT_SNAP_DISTANCE = 10.0f;
    public static final float CHASE_MIN_TRAVEL = 0.5f;
    public static final float CHASE_DRIFT_PER_TICK = 0.025f;
    public static final float FOCUS_OFFSET_Y = 1.0f;

    /**
     * Resulting eye, focus, and yaw state produced by a spring-arm step.
     */
    public record StepOutput(
            float yaw,
            float focusX,
            float focusY,
            float focusZ,
            float eyeX,
            float eyeY,
            float eyeZ
    ) {
    }

    /**
     * Advances focus tracking, optional chase cam, distance spring, uphill height memory,
     * and full occlusion resolution for a single frame.
     */
    public StepOutput step(
            CameraRigState state,
            float targetX,
            float targetY,
            float targetZ,
            float playerFacingYaw,
            float yaw,
            float pitch,
            float desiredDistance,
            float dt,
            boolean collisionEnabled,
            ZoneCollisionSystem collisionSystem
    ) {
        float ticks = Math.max(0.0f, dt) * 60.0f;
        updateDampedFocus(state, targetX, targetY - FOCUS_OFFSET_Y, targetZ, desiredDistance, ticks);

        float nextYaw = stepAutoChase(state, targetX, targetZ, playerFacingYaw, yaw, ticks);
        Vector3f dir = computeBackwardDirection(nextYaw, pitch);

        if (state.getUnlockHoldTicks() <= 0.0f && ticks > 0.0f) {
            stepDistanceSpring(state, desiredDistance, dir, ticks, collisionEnabled ? collisionSystem : null);
        }

        Vector3f eye = new Vector3f(
                state.getFocusX() + dir.x * state.getActualDistance(),
                state.getFocusY() + dir.y * state.getActualDistance(),
                state.getFocusZ() + dir.z * state.getActualDistance()
        );
        eye.y = applyUphillHeightMemory(state, eye.y);

        if (collisionEnabled && collisionSystem != null) {
            eye = CameraOcclusionResolver.resolve(
                    state, collisionSystem,
                    state.getFocusX(), state.getFocusY(), state.getFocusZ(),
                    eye.x, eye.y, eye.z, CLEARANCE_MARGIN
            );
        }

        decrementTimers(state, eye.y, ticks);
        return new StepOutput(
                nextYaw,
                state.getFocusX(), state.getFocusY(), state.getFocusZ(),
                eye.x, eye.y, eye.z
        );
    }

    /**
     * Resolves swept sphere-cast occlusion, floor/ceiling clearance, horizontal side-bar probes,
     * and final visibility ray without changing {@code state.desiredDistance}.
     */
    public Vector3f resolveOcclusion(
            CameraRigState state,
            ZoneCollisionSystem collisionSystem,
            float focusX,
            float focusY,
            float focusZ,
            float desiredEyeX,
            float desiredEyeY,
            float desiredEyeZ,
            float margin
    ) {
        return CameraOcclusionResolver.resolve(
                state, collisionSystem, focusX, focusY, focusZ,
                desiredEyeX, desiredEyeY, desiredEyeZ, margin
        );
    }

    /**
     * Updates the distance spring toward {@code desiredDistance} / {@code [REST_NEAR, REST_FAR]}
     * while enforcing the rear-wall guard so the eye does not bounce against a wall behind the player.
     */
    public void stepDistanceSpring(
            CameraRigState state,
            float desiredDistance,
            Vector3f backwardDir,
            float ticks,
            ZoneCollisionSystem collisionSystem
    ) {
        float actual = state.getActualDistance();
        float upperBound = Math.max(REST_FAR, desiredDistance);
        if (actual > 100.0f) {
            actual -= (actual - 100.0f) * rateAlpha(0.5f, ticks);
            state.setActualDistance(actual);
            return;
        }
        if (actual > upperBound) {
            actual -= (actual - upperBound) * rateAlpha(REEL_IN_RATE, ticks);
            state.setActualDistance(Math.max(desiredDistance, actual));
            return;
        }

        float pushTarget = Math.max(desiredDistance, Math.min(REST_NEAR, desiredDistance));
        if (actual >= pushTarget) {
            return;
        }
        float nextDist = actual + (pushTarget - actual) * rateAlpha(SPRING_OUT_RATE, ticks);
        nextDist = applyRearWallGuard(state, actual, nextDist, backwardDir, collisionSystem);
        state.setActualDistance(nextDist);
    }

    private float applyRearWallGuard(
            CameraRigState state,
            float currentDist,
            float nextDist,
            Vector3f backwardDir,
            ZoneCollisionSystem collisionSystem
    ) {
        if (collisionSystem == null) {
            return nextDist;
        }
        float probeDist = Math.max(REST_NEAR + 0.1f, nextDist + WALL_GAP);
        float fx = state.getFocusX();
        float fy = state.getFocusY();
        float fz = state.getFocusZ();
        float wallHit = collisionSystem.raycastCameraSegment(
                fx, fy, fz,
                fx + backwardDir.x * probeDist,
                fy + backwardDir.y * probeDist,
                fz + backwardDir.z * probeDist,
                0.05f
        );
        if (!Float.isFinite(wallHit)) {
            return nextDist;
        }
        return Math.min(nextDist, Math.max(currentDist, wallHit - WALL_GAP));
    }

    private void updateDampedFocus(
            CameraRigState state,
            float targetX,
            float targetFocusY,
            float targetZ,
            float desiredDistance,
            float ticks
    ) {
        if (!state.isFocusInitialized()) {
            state.snapFocus(targetX, targetFocusY, targetZ);
            state.setActualDistance(desiredDistance);
            return;
        }
        float dx = targetX - state.getFocusX();
        float dy = targetFocusY - state.getFocusY();
        float dz = targetZ - state.getFocusZ();
        if (dx * dx + dy * dy + dz * dz > TELEPORT_SNAP_DISTANCE * TELEPORT_SNAP_DISTANCE) {
            state.snapFocus(targetX, targetFocusY, targetZ);
            state.setActualDistance(desiredDistance);
            return;
        }
        if (ticks <= 0.0f) {
            return;
        }
        float alpha = rateAlpha(FOCUS_DAMP_PER_TICK, ticks);
        state.setFocusX(state.getFocusX() + dx * alpha);
        state.setFocusY(state.getFocusY() + dy * alpha);
        state.setFocusZ(state.getFocusZ() + dz * alpha);
    }

    private float stepAutoChase(
            CameraRigState state,
            float playerX,
            float playerZ,
            float playerYaw,
            float cameraYaw,
            float ticks
    ) {
        if (!state.isAutoChaseEnabled() || ticks <= 0.0f) {
            return cameraYaw;
        }
        if (state.updateChaseTravel(playerX, playerZ) <= CHASE_MIN_TRAVEL) {
            return cameraYaw;
        }
        if (state.getChaseHoldTicks() > 0) {
            int dec = Math.max(1, Math.round(ticks));
            state.setChaseHoldTicks(Math.max(0, state.getChaseHoldTicks() - dec));
            if (state.getChaseHoldTicks() > 0) {
                return cameraYaw;
            }
        }
        float diff = shortestSignedAngle(cameraYaw, playerYaw);
        float cosDiff = (float) Math.cos(Math.toRadians(diff));
        if (cosDiff > -0.5f && cosDiff < 0.99f) {
            return normalizeAngle(cameraYaw + diff * rateAlpha(CHASE_DRIFT_PER_TICK, ticks));
        }
        return cameraYaw;
    }

    private static float applyUphillHeightMemory(CameraRigState state, float eyeY) {
        if (state.getManualHoldTicks() > 0 || state.getUnlockHoldTicks() > 0.0f) {
            return eyeY;
        }
        float lastDy = state.getLastDy();
        float focusY = state.getFocusY();
        if (!Float.isFinite(lastDy) || eyeY >= focusY) {
            return eyeY;
        }
        float dy = Math.abs(eyeY - focusY);
        return dy < lastDy ? eyeY - (lastDy - dy) : eyeY;
    }

    private static void decrementTimers(CameraRigState state, float eyeY, float ticks) {
        if (state.getManualHoldTicks() > 0 && ticks > 0.0f) {
            state.setManualHoldTicks(Math.max(0, state.getManualHoldTicks() - Math.max(1, Math.round(ticks))));
        }
        if (state.getUnlockHoldTicks() > 0.0f && ticks > 0.0f) {
            state.setUnlockHoldTicks(Math.max(0.0f, state.getUnlockHoldTicks() - ticks));
        }
        state.setLastDy(Math.abs(eyeY - state.getFocusY()));
    }

    private static Vector3f computeBackwardDirection(float yawDeg, float pitchDeg) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        return new Vector3f(
                (float) (-cosPitch * Math.sin(yawRad)),
                (float) (-Math.sin(pitchRad)),
                (float) (-cosPitch * Math.cos(yawRad))
        );
    }

    static float rateAlpha(float perTickRate, float ticks) {
        return ticks <= 0.0f ? 0.0f : 1.0f - (float) Math.pow(1.0f - perTickRate, ticks);
    }

    private static float shortestSignedAngle(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360.0f;
        if (diff > 180.0f) {
            diff -= 360.0f;
        } else if (diff < -180.0f) {
            diff += 360.0f;
        }
        return diff;
    }

    private static float normalizeAngle(float degrees) {
        float norm = degrees % 360.0f;
        if (norm < 0.0f) {
            norm += 360.0f;
        }
        return norm == 360.0f ? 0.0f : norm;
    }
}

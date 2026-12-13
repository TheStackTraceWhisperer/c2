package com.example.client.desktop.scene;

import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Lock-on camera controller framing the eased midpoint between player and target inside a
 * focal-scaled cone and distance envelope, followed by the shared occlusion tail.
 */
public final class LockOnCameraController {

    public static final float ATTACH_HEIGHT = 1.0f;
    public static final float LOOK_EASE_PER_TICK = 0.25f;
    public static final float LOCK_WALL_GAP = 0.2f;

    /**
     * Resulting lock-on look, eye, and derived yaw/pitch coordinates.
     */
    public record Output(
            float lookX,
            float lookY,
            float lookZ,
            float eyeX,
            float eyeY,
            float eyeZ,
            float yawDeg,
            float pitchDeg
    ) {
    }

    /**
     * Advances lock-on framing toward the midpoint between player and active lock target,
     * applying cone clamping, distance framing, and shared terrain occlusion.
     */
    public Output step(
            CameraRigState state,
            float playerX,
            float playerY,
            float playerZ,
            float currentEyeX,
            float currentEyeY,
            float currentEyeZ,
            float fovDegrees,
            float dt,
            boolean collisionEnabled,
            ZoneCollisionSystem collisionSystem
    ) {
        float ticks = Math.max(0.0f, dt) * 60.0f;
        float k = ticks <= 0.0f ? 1.0f : CameraSpringArm.rateAlpha(LOOK_EASE_PER_TICK, ticks);

        Vector3f playerAttach = new Vector3f(playerX, playerY - ATTACH_HEIGHT, playerZ);
        Vector3f targetAttach = new Vector3f(
                state.getLockTargetX(),
                state.getLockTargetY() - ATTACH_HEIGHT,
                state.getLockTargetZ()
        );
        Vector3f midpoint = new Vector3f(playerAttach).lerp(targetAttach, 0.5f);

        Vector3f look = state.isFocusInitialized()
                ? new Vector3f(state.getFocusX(), state.getFocusY(), state.getFocusZ()).lerp(midpoint, k)
                : new Vector3f(midpoint);
        state.setFocusX(look.x);
        state.setFocusY(look.y);
        state.setFocusZ(look.z);
        state.setFocusInitialized(true);

        Vector3f eye = computeFramedEye(playerX, playerY, playerZ, state, look, currentEyeX, currentEyeY, currentEyeZ, fovDegrees, k);
        if (collisionEnabled && collisionSystem != null) {
            eye = resolveLockOcclusion(collisionSystem, playerAttach, look, eye);
        }

        Vector3f lookDir = new Vector3f(look).sub(eye);
        float derivedYaw = deriveYaw(lookDir);
        float derivedPitch = derivePitch(lookDir);
        state.setActualDistance(Math.max(SceneCamera.MIN_COLLISION_DISTANCE, lookDir.length()));

        return new Output(look.x, look.y, look.z, eye.x, eye.y, eye.z, derivedYaw, derivedPitch);
    }

    private static Vector3f computeFramedEye(
            float playerX,
            float playerY,
            float playerZ,
            CameraRigState state,
            Vector3f look,
            float currentEyeX,
            float currentEyeY,
            float currentEyeZ,
            float fovDegrees,
            float k
    ) {
        Vector3f playerPos = new Vector3f(playerX, playerY, playerZ);
        Vector3f targetPos = new Vector3f(state.getLockTargetX(), state.getLockTargetY(), state.getLockTargetZ());
        float d = playerPos.distance(targetPos);

        Vector3f e = new Vector3f(playerPos).sub(targetPos);
        if (e.lengthSquared() <= 1e-6f) {
            e.set(1.0f, 0.0f, 0.0f);
        } else {
            e.normalize();
        }

        Vector3f dv = new Vector3f(currentEyeX - look.x, currentEyeY - look.y, currentEyeZ - look.z);
        float len = Math.max(1e-3f, dv.length());
        Vector3f dir = dv.div(len);

        float focal = fovToRetailFocal(fovDegrees);
        float near = (7.2f + 0.125f * d) * focal * 0.001f;
        float far = (8.6f + 0.125f * d) * focal * 0.001f;
        float allowed = (float) Math.atan(4.0f / Math.max(0.1f, near + d));

        float dot = Math.max(-1.0f, Math.min(1.0f, dir.dot(e)));
        float angle = (float) Math.acos(dot);
        if (angle > allowed) {
            Vector3f axis = new Vector3f(dir).cross(e);
            if (axis.lengthSquared() <= 1e-6f) {
                axis.set(0.0f, -1.0f, 0.0f);
            } else {
                axis.normalize();
            }
            new Quaternionf().fromAxisAngleRad(axis, angle - allowed).transform(dir);
        }

        float minGoal = near + d * 0.5f;
        float maxGoal = far + d * 0.5f;
        float goal = Math.max(minGoal, Math.min(maxGoal, len));
        float framedLen = len + (goal - len) * k;
        return new Vector3f(look).fma(framedLen, dir);
    }

    private static Vector3f resolveLockOcclusion(
            ZoneCollisionSystem collisionSystem,
            Vector3f playerAttach,
            Vector3f look,
            Vector3f eye
    ) {
        float dist = eye.distance(playerAttach);
        if (dist > 1e-4f) {
            float hit = collisionSystem.raycastCameraSegment(
                    playerAttach.x, playerAttach.y, playerAttach.z,
                    eye.x, eye.y, eye.z,
                    0.05f
            );
            if (Float.isFinite(hit) && hit < dist) {
                float clamped = Math.max(SceneCamera.MIN_COLLISION_DISTANCE, hit - LOCK_WALL_GAP);
                Vector3f dir = new Vector3f(eye).sub(playerAttach).div(dist);
                eye.set(playerAttach).add(dir.mul(clamped));
            }
        }
        CameraOcclusionResolver.applyFloorAndCeilingClearance(collisionSystem, look.y, eye, CameraSpringArm.CLEARANCE_MARGIN);
        CameraOcclusionResolver.applySideBarNudge(collisionSystem, look, eye);
        return eye;
    }

    static float fovToRetailFocal(float fovDegrees) {
        double halfRad = Math.toRadians(Math.max(10.0f, Math.min(120.0f, fovDegrees)) * 0.5f);
        float tanHalf = (float) Math.tan(halfRad);
        return tanHalf > 1e-4f ? 163.2f / tanHalf : 350.0f;
    }

    private static float deriveYaw(Vector3f lookDir) {
        float horiz = (float) Math.hypot(lookDir.x, lookDir.z);
        if (horiz <= 1e-4f) {
            return 0.0f;
        }
        float deg = (float) Math.toDegrees(Math.atan2(lookDir.x, lookDir.z));
        deg %= 360.0f;
        return deg < 0.0f ? deg + 360.0f : deg;
    }

    private static float derivePitch(Vector3f lookDir) {
        float horiz = (float) Math.hypot(lookDir.x, lookDir.z);
        return (float) Math.toDegrees(Math.atan2(lookDir.y, horiz));
    }
}

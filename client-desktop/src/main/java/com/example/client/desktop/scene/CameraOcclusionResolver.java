package com.example.client.desktop.scene;

import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.joml.Vector3f;

/**
 * Package-private camera occlusion solver performing swept sphere-cast pull-in,
 * floor/ceiling clearance, horizontal side-bar probes, and final visibility checks.
 */
final class CameraOcclusionResolver {

    private CameraOcclusionResolver() {
    }

    static Vector3f resolve(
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
        Vector3f eye = new Vector3f(desiredEyeX, desiredEyeY, desiredEyeZ);
        if (collisionSystem == null) {
            return eye;
        }

        Vector3f focus = new Vector3f(focusX, focusY, focusZ);
        float targetDist = eye.distance(focus);
        if (targetDist > 1e-4f) {
            float hitDist = collisionSystem.sphereCastCamera(
                    focusX, focusY, focusZ,
                    desiredEyeX, desiredEyeY, desiredEyeZ,
                    CameraSpringArm.SPHERE_RADIUS,
                    0.05f
            );
            if (Float.isFinite(hitDist) && hitDist < targetDist) {
                float clamped = Math.max(SceneCamera.MIN_COLLISION_DISTANCE, hitDist - margin);
                Vector3f dir = new Vector3f(eye).sub(focus).div(targetDist);
                eye.set(focus).add(dir.mul(clamped));
                state.setActualDistance(clamped);
            }
        }

        applyFloorAndCeilingClearance(collisionSystem, focusY, eye, margin);
        applySideBarNudge(collisionSystem, focus, eye);
        applyFinalVisibilityRay(collisionSystem, focus, eye, margin);
        return eye;
    }

    static void applyFloorAndCeilingClearance(
            ZoneCollisionSystem collisionSystem,
            float focusY,
            Vector3f eye,
            float margin
    ) {
        float floorY = collisionSystem.findFloorY(eye.x, eye.z, focusY - 0.5f);
        if (Float.isFinite(floorY) && (floorY - eye.y) <= 10.0f && eye.y > floorY - margin) {
            eye.y = floorY - margin;
            return;
        }
        float ceilDist = collisionSystem.raycastCameraSegment(
                eye.x + 1e-6f, eye.y, eye.z + 1e-6f,
                eye.x + 1e-6f, eye.y - 10.0f, eye.z + 1e-6f,
                0.01f
        );
        if (Float.isFinite(ceilDist)) {
            float ceilY = eye.y - ceilDist;
            if (eye.y < ceilY + margin) {
                float candidateY = ceilY + margin;
                if (!Float.isFinite(floorY) || candidateY <= floorY - margin) {
                    eye.y = candidateY;
                }
            }
        }
    }

    static void applySideBarNudge(ZoneCollisionSystem collisionSystem, Vector3f focus, Vector3f eye) {
        Vector3f toEye = new Vector3f(eye).sub(focus);
        Vector3f side = new Vector3f(0.0f, -1.0f, 0.0f).cross(toEye);
        float len = side.length();
        if (len <= 1e-5f) {
            return;
        }
        side.div(len);

        float half = CameraSpringArm.SIDE_BAR_HALF_WIDTH;
        Vector3f left = new Vector3f(eye).fma(-half, side);
        Vector3f right = new Vector3f(eye).fma(half, side);

        float hitFromRight = collisionSystem.raycastCameraSegment(right.x, right.y, right.z, left.x, left.y, left.z, 0.001f);
        float hitFromLeft = collisionSystem.raycastCameraSegment(left.x, left.y, left.z, right.x, right.y, right.z, 0.001f);

        boolean hasRight = Float.isFinite(hitFromRight);
        boolean hasLeft = Float.isFinite(hitFromLeft);
        if (!hasRight && !hasLeft) {
            return;
        }
        if (hasRight && hasLeft) {
            Vector3f p1 = new Vector3f(right).fma(-hitFromRight, side);
            Vector3f p2 = new Vector3f(left).fma(hitFromLeft, side);
            if (p1.distance(p2) < 1e-4f) {
                return;
            }
        }
        Vector3f out = new Vector3f(eye);
        if (hasRight) {
            float signedX = half - hitFromRight;
            out.set(eye).fma(signedX + half, side);
        }
        if (hasLeft) {
            float signedX = -half + hitFromLeft;
            out.set(eye).fma(signedX - half, side);
        }
        eye.set(out);
    }

    private static void applyFinalVisibilityRay(
            ZoneCollisionSystem collisionSystem,
            Vector3f focus,
            Vector3f eye,
            float margin
    ) {
        float dist = eye.distance(focus);
        if (dist <= 1e-4f) {
            return;
        }
        float hit = collisionSystem.raycastCameraSegment(focus.x, focus.y, focus.z, eye.x, eye.y, eye.z, 0.05f);
        if (Float.isFinite(hit) && hit < dist) {
            float clamped = Math.max(SceneCamera.MIN_COLLISION_DISTANCE, hit - Math.min(0.20f, margin));
            Vector3f dir = new Vector3f(eye).sub(focus).div(dist);
            eye.set(focus).add(dir.mul(clamped));
        }
    }
}

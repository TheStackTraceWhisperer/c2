package com.example.zone.collision;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.DynamicCollisionRegistry;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.common.protocol.MovementFlags;

import java.util.Optional;

/**
 * Vertical floor-clamping and airborne jump/fall validation helper for {@link ZoneCollisionService}.
 */
final class ZoneVerticalClamp {

    private static final float GROUNDED_PENETRATION_TOLERANCE = 0.15f;
    private static final float AIRBORNE_PENETRATION_EPSILON = 1.0e-4f;
    private static final float AIRBORNE_RAY_HEIGHT_OFFSET = 0.15f;

    private ZoneVerticalClamp() {
    }

    static ZoneCollisionService.MovementValidationResult clampVertical(
            CollisionMap map,
            DynamicCollisionRegistry dynamicRegistry,
            float startX,
            float startY,
            float startZ,
            float finalX,
            float targetY,
            float finalZ,
            int moveFlags,
            float maxStep,
            float maxJump,
            boolean wallReconciled,
            String wallReason
    ) {
        if (dynamicRegistry != null) {
            Optional<DynamicCollisionRegistry.LiftRide> lift = dynamicRegistry.queryLiftAt(
                    new Vector3f(startX, startY, startZ), new Vector3f(finalX, targetY, finalZ));
            if (lift.isPresent()) {
                return new ZoneCollisionService.MovementValidationResult(
                        finalX, lift.get().floorY(), finalZ, wallReconciled, wallReason);
            }
        }

        boolean airborne = (moveFlags & (MovementFlags.JUMP | MovementFlags.FALLING)) != 0;
        float castStartY = Math.min(startY, targetY);
        float rayHeightOffset = airborne ? AIRBORNE_RAY_HEIGHT_OFFSET : maxStep;
        Optional<RayHit> floorHit = map.raycastFloor(
                new Vector3f(finalX, castStartY, finalZ),
                rayHeightOffset,
                ZoneCollisionService.DEFAULT_FLOOR_RAY_MAX_DISTANCE,
                true
        );

        if (floorHit.isEmpty()) {
            return new ZoneCollisionService.MovementValidationResult(
                    finalX, targetY, finalZ, wallReconciled, wallReason);
        }

        float floorY = floorHit.get().point().y();
        float heightAboveFloor = floorY - targetY;
        float startHeightAboveFloor = floorY - startY;

        if (heightAboveFloor < 0.0f) {
            return handleFloorPenetration(
                    finalX, finalZ, floorY, heightAboveFloor, airborne, wallReconciled, wallReason);
        }
        if (!airborne) {
            return handleGroundedClamp(
                    finalX, finalZ, floorY, heightAboveFloor, maxStep, maxJump, wallReconciled, wallReason);
        }
        return handleAirborneClamp(
                startY, finalX, targetY, finalZ, floorY, heightAboveFloor, startHeightAboveFloor,
                moveFlags, maxJump, wallReconciled, wallReason);
    }

    private static ZoneCollisionService.MovementValidationResult handleFloorPenetration(
            float finalX,
            float finalZ,
            float floorY,
            float heightAboveFloor,
            boolean airborne,
            boolean wallReconciled,
            String wallReason
    ) {
        boolean penetrated = (airborne && heightAboveFloor < -AIRBORNE_PENETRATION_EPSILON)
                || heightAboveFloor < -GROUNDED_PENETRATION_TOLERANCE;
        return new ZoneCollisionService.MovementValidationResult(
                finalX, floorY, finalZ,
                wallReconciled || penetrated,
                penetrated ? "FLOOR_PENETRATION" : wallReason
        );
    }

    private static ZoneCollisionService.MovementValidationResult handleGroundedClamp(
            float finalX,
            float finalZ,
            float floorY,
            float heightAboveFloor,
            float maxStep,
            float maxJump,
            boolean wallReconciled,
            String wallReason
    ) {
        if (heightAboveFloor > maxStep) {
            String reason = (heightAboveFloor > maxJump) ? "EXCEEDED_MAX_JUMP_HEIGHT" : "FLOATING_CLAMP";
            return new ZoneCollisionService.MovementValidationResult(finalX, floorY, finalZ, true, reason);
        }
        return new ZoneCollisionService.MovementValidationResult(
                finalX, floorY, finalZ, wallReconciled, wallReason);
    }

    private static ZoneCollisionService.MovementValidationResult handleAirborneClamp(
            float startY,
            float finalX,
            float targetY,
            float finalZ,
            float floorY,
            float heightAboveFloor,
            float startHeightAboveFloor,
            int moveFlags,
            float maxJump,
            boolean wallReconciled,
            String wallReason
    ) {
        if (targetY < startY && heightAboveFloor > maxJump) {
            float clampedY = (startHeightAboveFloor <= maxJump) ? (floorY - maxJump) : startY;
            return new ZoneCollisionService.MovementValidationResult(
                    finalX, clampedY, finalZ, true, "EXCEEDED_MAX_JUMP_HEIGHT");
        }
        if (targetY > startY && (targetY - startY) > ZoneCollisionService.MAX_TERMINAL_FALL_STEP) {
            float clampedY = startY + ZoneCollisionService.MAX_TERMINAL_FALL_STEP;
            return new ZoneCollisionService.MovementValidationResult(
                    finalX, clampedY, finalZ, true, "EXCEEDED_TERMINAL_FALL_VELOCITY");
        }
        if (targetY == startY && heightAboveFloor > maxJump && (moveFlags & MovementFlags.FALLING) == 0) {
            float clampedY = (startHeightAboveFloor <= maxJump) ? (floorY - maxJump) : startY;
            return new ZoneCollisionService.MovementValidationResult(
                    finalX, clampedY, finalZ, true, "EXCEEDED_MAX_JUMP_HEIGHT");
        }
        return new ZoneCollisionService.MovementValidationResult(
                finalX, targetY, finalZ, wallReconciled, wallReason);
    }
}

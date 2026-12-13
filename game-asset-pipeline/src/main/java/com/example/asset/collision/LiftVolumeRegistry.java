package com.example.asset.collision;

import com.example.asset.geometry.Vector3f;
import com.example.asset.interaction.ZoneInteraction;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime lift shaft registry backing {@link DynamicCollisionRegistry}.
 */
final class LiftVolumeRegistry {

    private final Map<String, LiftVolume> lifts = new ConcurrentHashMap<>();
    private final Map<String, Float> liftFloorHeights = new ConcurrentHashMap<>();

    void registerLift(ZoneInteraction interaction) {
        if (interaction == null || !interaction.isLift()) {
            return;
        }
        registerLift(
                interaction.getSourceId(),
                interaction.getPosition(),
                interaction.getSize(),
                interaction.getOrientation().y(),
                interaction.liftFloorY(0),
                interaction.liftFloorY(1),
                interaction.liftSurfaceType()
        );
    }

    void registerLift(
            String liftId,
            Vector3f center,
            Vector3f size,
            float yawRadians,
            float floor0Y,
            float floor1Y,
            byte surfaceType
    ) {
        if (liftId == null || liftId.isBlank() || center == null || size == null) {
            return;
        }
        Vector3f half = new Vector3f(
                Math.abs(size.x()) * 0.5f,
                Math.abs(size.y()) * 0.5f,
                Math.abs(size.z()) * 0.5f
        );
        lifts.put(liftId, new LiftVolume(liftId, center, half, yawRadians, floor0Y, floor1Y, surfaceType));
        liftFloorHeights.putIfAbsent(liftId, floor0Y);
    }

    void setLiftFloor(String liftId, int floorIndex) {
        LiftVolume lift = lifts.get(liftId);
        if (lift != null) {
            liftFloorHeights.put(liftId, floorIndex <= 0 ? lift.floor0Y() : lift.floor1Y());
        }
    }

    void setLiftFloorY(String liftId, float floorY) {
        if (liftId != null && lifts.containsKey(liftId) && Float.isFinite(floorY)) {
            liftFloorHeights.put(liftId, floorY);
        }
    }

    Optional<DynamicCollisionRegistry.LiftRide> queryLiftAt(Vector3f from, Vector3f to) {
        for (LiftVolume lift : lifts.values()) {
            if (lift.contains(from) || lift.contains(to)) {
                float y = liftFloorHeights.getOrDefault(lift.liftId(), lift.floor0Y());
                return Optional.of(new DynamicCollisionRegistry.LiftRide(lift.liftId(), y, lift.surfaceType()));
            }
        }
        return Optional.empty();
    }
}

package com.example.asset.collision;

import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.asset.interaction.ZoneInteraction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime registry for late-resolved dynamic collision volumes: toggleable door OBBs ({@code _})
 * and vertical elevator shafts ({@code @}).
 */
public final class DynamicCollisionRegistry {

    public record LiftRide(String liftId, float floorY, byte surfaceType) {
    }

    private record DoorVolume(
            String doorId,
            BoundingBox worldBounds,
            List<CollisionTriangle> triangles
    ) {
    }

    private final Map<String, DoorVolume> doors = new ConcurrentHashMap<>();
    private final Map<String, Boolean> doorSolidState = new ConcurrentHashMap<>();
    private final LiftVolumeRegistry liftRegistry = new LiftVolumeRegistry();

    public void registerInteractions(List<ZoneInteraction> interactions) {
        if (interactions == null) {
            return;
        }
        for (ZoneInteraction interaction : interactions) {
            if (interaction.isDoor()) {
                registerDoor(interaction);
            } else if (interaction.isLift()) {
                registerLift(interaction);
            }
        }
    }

    public void registerDoor(ZoneInteraction interaction) {
        if (interaction == null || !interaction.isDoor()) {
            return;
        }
        String doorId = interaction.getSourceId();
        registerDoor(doorId, interaction.getPosition(), interaction.getSize(),
                interaction.getOrientation().y(), true);
    }

    public void registerDoor(String doorId, Vector3f center, Vector3f size, float yawRadians, boolean solid) {
        if (doorId == null || doorId.isBlank() || center == null || size == null) {
            return;
        }
        List<CollisionTriangle> tris = DoorObbHelper.buildObbTriangles(center, size, yawRadians);
        doors.put(doorId, new DoorVolume(doorId, DoorObbHelper.boundsOf(tris), tris));
        doorSolidState.put(doorId, solid);
    }

    public void setDoorOpen(String doorId, boolean open) {
        setDoorSolid(doorId, !open);
    }

    public void setDoorSolid(String doorId, boolean solid) {
        if (doorId != null && doors.containsKey(doorId)) {
            doorSolidState.put(doorId, solid);
        }
    }

    public boolean isDoorSolid(String doorId) {
        return Boolean.TRUE.equals(doorSolidState.get(doorId));
    }

    public void registerLift(ZoneInteraction interaction) {
        liftRegistry.registerLift(interaction);
    }

    public void registerLift(
            String liftId,
            Vector3f center,
            Vector3f size,
            float yawRadians,
            float floor0Y,
            float floor1Y,
            byte surfaceType
    ) {
        liftRegistry.registerLift(liftId, center, size, yawRadians, floor0Y, floor1Y, surfaceType);
    }

    public void setLiftFloor(String liftId, int floorIndex) {
        liftRegistry.setLiftFloor(liftId, floorIndex);
    }

    public void setLiftFloorY(String liftId, float floorY) {
        liftRegistry.setLiftFloorY(liftId, floorY);
    }

    public Optional<LiftRide> queryLiftAt(Vector3f from, Vector3f to) {
        return liftRegistry.queryLiftAt(from, to);
    }

    public List<CollisionTriangle> activeDoorTrianglesInBounds(BoundingBox bounds) {
        if (doors.isEmpty()) {
            return List.of();
        }
        List<CollisionTriangle> result = new ArrayList<>();
        for (DoorVolume door : doors.values()) {
            if (isDoorSolid(door.doorId()) && (bounds == null || door.worldBounds().intersects(bounds))) {
                result.addAll(door.triangles());
            }
        }
        return result;
    }

    public Optional<RayHit> raycastActiveDoors(Vector3f start, Vector3f end, float minDistance) {
        if (doors.isEmpty() || start == null || end == null) {
            return Optional.empty();
        }
        Vector3f diff = end.sub(start);
        float len = diff.length();
        if (len < 1e-5f) {
            return Optional.empty();
        }
        Vector3f dir = diff.div(len);
        BoundingBox segBox = BoundingBox.builder().include(start).include(end).build();

        RayHit closest = null;
        for (DoorVolume door : doors.values()) {
            if (isDoorSolid(door.doorId()) && door.worldBounds().intersects(segBox)) {
                closest = DoorObbHelper.raycastTriangles(door.triangles(), start, dir, len, minDistance, closest);
            }
        }
        return Optional.ofNullable(closest);
    }
}

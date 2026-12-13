package com.example.asset.collision;

import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Ray;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.RayTriangleCollider;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.Vector3f;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Broadphase culling and raycast query helpers for {@link CollisionMap}.
 */
final class CollisionMapQueries {

    record FloorHitResult(RayHit hit, CollisionTransform transform, Vector3f normal,
                          com.example.asset.geometry.TerrainType terrainType) {
    }

    private CollisionMapQueries() {
    }

    static boolean isValidPoint(Vector3f p) {
        return p != null && Float.isFinite(p.x()) && Float.isFinite(p.y()) && Float.isFinite(p.z());
    }

    static Optional<FloorHitResult> raycastFloor(
            CollisionMap map,
            Vector3f position,
            float rayHeightOffset,
            float maxDistance,
            boolean ignoreWalls
    ) {
        if (!isValidPoint(position) || !Float.isFinite(rayHeightOffset)
                || Float.isNaN(maxDistance) || maxDistance < 0.0f) {
            return Optional.empty();
        }

        Vector3f rayOrigin = new Vector3f(position.x(), position.y() - rayHeightOffset, position.z());
        Ray ray = Ray.downwards(rayOrigin);
        Float maxDistBoxed = Float.isFinite(maxDistance) ? maxDistance : null;
        float rayMaxY = Float.isFinite(maxDistance) ? rayOrigin.y() + maxDistance : Float.POSITIVE_INFINITY;

        List<CollisionObjectGroup> groups = map.getNearbyGroups(position, 1);
        if (groups.isEmpty()) {
            groups = map.getNearbyGroups(position, 2);
        }

        Set<CollisionObject> seenObjects = Collections.newSetFromMap(new IdentityHashMap<>());
        FloorHitResult best = null;

        for (CollisionObjectGroup group : groups) {
            for (CollisionObject obj : group.collisionObjects()) {
                if (obj == null || !seenObjects.add(obj)
                        || !objectOverlapsVerticalRay(obj, position.x(), position.z(), rayOrigin.y(), rayMaxY)) {
                    continue;
                }
                best = testFloorObject(obj, ray, maxDistBoxed, ignoreWalls, best);
            }
        }
        return Optional.ofNullable(best);
    }

    static Optional<Float> queryWaterSurface(CollisionMap map, Vector3f position) {
        Optional<FloorHitResult> floor = raycastFloor(map, position, 0.5f, 0.9f, true);
        if (floor.isEmpty()) {
            return Optional.empty();
        }
        FloorHitResult res = floor.get();
        float deltaY = res.hit().point().y() - position.y();
        if (deltaY > 0.4f || res.terrainType() != TerrainType.DEEP_WATER) {
            return Optional.empty();
        }
        return Optional.of(res.transform().waterHeight());
    }

    private static boolean objectOverlapsVerticalRay(
            CollisionObject obj, float x, float z, float minY, float maxY) {
        CollisionTransform xf = obj.transform();
        if (xf.yMax() < minY || xf.yMin() > maxY) {
            return false;
        }
        BoundingBox bbox = obj.worldSpaceBoundingBox();
        return bbox.min().x() <= x && bbox.max().x() >= x
                && bbox.min().z() <= z && bbox.max().z() >= z
                && bbox.max().y() >= minY && bbox.min().y() <= maxY;
    }

    private static FloorHitResult testFloorObject(
            CollisionObject obj,
            Ray ray,
            Float maxDistBoxed,
            boolean ignoreWalls,
            FloorHitResult currentBest
    ) {
        FloorHitResult best = currentBest;
        for (CollisionTriangle tri : obj.worldSpaceTriangles()) {
            if (ignoreWalls && (tri.flags().isHitWall() || tri.normal().y() > -CollisionMap.WALL_NORMAL_Y_MAX)) {
                continue;
            }
            Optional<RayHit> hit = RayTriangleCollider.intersect(
                    tri, ray.origin(), ray.direction(), false, maxDistBoxed);
            if (hit.isPresent() && (best == null || hit.get().distance() < best.hit().distance())) {
                best = new FloorHitResult(hit.get(), obj.transform(), tri.normal(), tri.terrainType());
            }
        }
        return best;
    }
}

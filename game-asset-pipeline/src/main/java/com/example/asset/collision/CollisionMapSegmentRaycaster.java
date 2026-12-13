package com.example.asset.collision;

import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.RayTriangleCollider;
import com.example.asset.geometry.Vector3f;

import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Segment and camera-raycast query helpers for {@link CollisionMap}.
 */
final class CollisionMapSegmentRaycaster {

    private CollisionMapSegmentRaycaster() {
    }

    static Optional<RayHit> raycastSegment(
            CollisionMap map,
            Vector3f start,
            Vector3f end,
            float minDistance,
            Predicate<CollisionTriangle> triangleFilter
    ) {
        BiPredicate<CollisionObject, CollisionTriangle> filter = triangleFilter == null
                ? null
                : (obj, tri) -> triangleFilter.test(tri);
        return raycastWithObjectFilter(map, start, end, minDistance, filter);
    }

    static Optional<RayHit> raycastCameraSegment(
            CollisionMap map,
            Vector3f start,
            Vector3f end,
            float minDistance,
            DynamicCollisionRegistry dynamicRegistry
    ) {
        Optional<RayHit> staticHit = raycastWithObjectFilter(
                map,
                start,
                end,
                minDistance,
                (obj, tri) -> !tri.flags().isCameraPassThrough(obj.transform().miscFlags())
        );
        if (dynamicRegistry == null) {
            return staticHit;
        }
        Optional<RayHit> doorHit = dynamicRegistry.raycastActiveDoors(start, end, minDistance);
        if (doorHit.isEmpty()) {
            return staticHit;
        }
        if (staticHit.isEmpty() || doorHit.get().distance() < staticHit.get().distance()) {
            return doorHit;
        }
        return staticHit;
    }

    private static Optional<RayHit> raycastWithObjectFilter(
            CollisionMap map,
            Vector3f start,
            Vector3f end,
            float minDistance,
            BiPredicate<CollisionObject, CollisionTriangle> filter
    ) {
        if (!CollisionMapQueries.isValidPoint(start) || !CollisionMapQueries.isValidPoint(end)
                || !Float.isFinite(minDistance)) {
            return Optional.empty();
        }
        Vector3f diff = end.sub(start);
        float len = diff.length();
        if (len < 1e-5f) {
            return Optional.empty();
        }
        Vector3f dir = diff.div(len);
        BoundingBox segBox = BoundingBox.builder().include(start).include(end).build();

        RayHit closestHit = null;
        for (CollisionObject obj : map.getObjectsAlongSegment(start.x(), start.z(), end.x(), end.z())) {
            if (!objectOverlapsSegment(obj, segBox)) {
                continue;
            }
            closestHit = testSegmentObject(obj, start, dir, len, minDistance, filter, closestHit);
        }
        return Optional.ofNullable(closestHit);
    }

    private static boolean objectOverlapsSegment(CollisionObject obj, BoundingBox segBox) {
        CollisionTransform xf = obj.transform();
        if (xf.yMax() < segBox.min().y() || xf.yMin() > segBox.max().y()) {
            return false;
        }
        return obj.worldSpaceBoundingBox().intersects(segBox);
    }

    private static RayHit testSegmentObject(
            CollisionObject obj,
            Vector3f start,
            Vector3f dir,
            float len,
            float minDistance,
            BiPredicate<CollisionObject, CollisionTriangle> filter,
            RayHit currentBest
    ) {
        RayHit best = currentBest;
        for (CollisionTriangle tri : obj.worldSpaceTriangles()) {
            if (filter != null && !filter.test(obj, tri)) {
                continue;
            }
            Optional<RayHit> hit = RayTriangleCollider.intersect(tri, start, dir, false, len);
            if (hit.isPresent() && hit.get().distance() >= minDistance) {
                if (best == null || hit.get().distance() < best.distance()) {
                    best = hit.get();
                }
            }
        }
        return best;
    }
}

package com.ffxi.viewer.renderer;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.geometry.CollisionTriangle;
import org.joml.FrustumIntersection;
import org.joml.Vector3f;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Package-private frustum culling, cached floor-transform queries, and ground-triangle
 * collection helper for {@link RetailActorShadowRenderer}.
 */
final class RetailShadowGeometry {

    private static final float FLOOR_MOVE_THRESHOLD_SQ = 0.0025f;
    private static final float MAX_RANGE_Y = 2.5f;

    private record CachedFloor(float x, float y, float z, CollisionTransform transform) {
    }

    private final Set<CollisionObject> seenObjects = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<RetailActorShadowRenderer.ActorShadowSource, CachedFloor> floorCache = new IdentityHashMap<>();
    private CollisionMap cachedCollisionMap;

    boolean isVisibleInFrustum(FrustumIntersection frustum, float x, float y, float z, float radius) {
        return frustum == null || frustum.testSphere(x, y - 0.8f, z, radius);
    }

    CollisionTransform findFloorTransformCached(
            CollisionMap map,
            RetailActorShadowRenderer.ActorShadowSource actor,
            float ax,
            float ay,
            float az
    ) {
        if (map == null || actor == null) {
            return null;
        }
        if (cachedCollisionMap != map) {
            floorCache.clear();
            cachedCollisionMap = map;
        }
        CachedFloor cached = floorCache.get(actor);
        if (cached != null) {
            float dx = ax - cached.x();
            float dy = ay - cached.y();
            float dz = az - cached.z();
            if (dx * dx + dy * dy + dz * dz <= FLOOR_MOVE_THRESHOLD_SQ) {
                return cached.transform();
            }
        }
        CollisionTransform resolved = map
                .findFloorTransform(new com.example.asset.geometry.Vector3f(ax, ay, az), 0.5f, 4.0f)
                .orElse(null);
        floorCache.put(actor, new CachedFloor(ax, ay, az, resolved));
        return resolved;
    }

    void appendNearbyShadowTriangles(
            CollisionMap collisionMap,
            float ax,
            float ay,
            float az,
            float projectedSize,
            boolean silhouetteMode,
            List<CollisionTriangle> out
    ) {
        out.clear();
        List<CollisionObjectGroup> groups = collisionMap.getNearbyGroups(
                new com.example.asset.geometry.Vector3f(ax, ay, az), 1
        );
        if (groups.isEmpty()) {
            return;
        }
        float maxRangeXZ = Math.max(3.0f, projectedSize * 3.0f);
        seenObjects.clear();
        for (CollisionObjectGroup group : groups) {
            appendGroupTriangles(group, ax, ay, az, maxRangeXZ, silhouetteMode, out);
        }
    }

    private void appendGroupTriangles(
            CollisionObjectGroup group,
            float ax,
            float ay,
            float az,
            float maxRangeXZ,
            boolean silhouetteMode,
            List<CollisionTriangle> out
    ) {
        for (CollisionObject obj : group.collisionObjects()) {
            if (obj == null || !seenObjects.add(obj)) {
                continue;
            }
            for (CollisionTriangle tri : obj.worldSpaceTriangles()) {
                if ((silhouetteMode || !tri.flags().isHitWall())
                        && triangleOverlapsActorShadow(tri, ax, ay, az, maxRangeXZ, MAX_RANGE_Y)) {
                    out.add(tri);
                }
            }
        }
    }

    static boolean triangleOverlapsActorShadow(
            CollisionTriangle tri,
            float ax,
            float ay,
            float az,
            float maxRangeXZ,
            float maxRangeY
    ) {
        com.example.asset.geometry.Vector3f v0 = tri.v0();
        com.example.asset.geometry.Vector3f v1 = tri.v1();
        com.example.asset.geometry.Vector3f v2 = tri.v2();
        float minX = Math.min(v0.x(), Math.min(v1.x(), v2.x()));
        float maxX = Math.max(v0.x(), Math.max(v1.x(), v2.x()));
        if (maxX < ax - maxRangeXZ || minX > ax + maxRangeXZ) {
            return false;
        }
        float minZ = Math.min(v0.z(), Math.min(v1.z(), v2.z()));
        float maxZ = Math.max(v0.z(), Math.max(v1.z(), v2.z()));
        if (maxZ < az - maxRangeXZ || minZ > az + maxRangeXZ) {
            return false;
        }
        float minY = Math.min(v0.y(), Math.min(v1.y(), v2.y()));
        float maxY = Math.max(v0.y(), Math.max(v1.y(), v2.y()));
        return !(maxY < ay - maxRangeY || minY > ay + maxRangeY);
    }

    static float distSq(Vector3f cameraPos, float x, float y, float z) {
        float dx = cameraPos.x - x;
        float dy = cameraPos.y - y;
        float dz = cameraPos.z - z;
        return dx * dx + dy * dy + dz * dz;
    }
}

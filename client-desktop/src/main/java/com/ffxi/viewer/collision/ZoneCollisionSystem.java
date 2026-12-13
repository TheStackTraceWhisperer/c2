package com.ffxi.viewer.collision;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.collision.DynamicCollisionRegistry;
import com.example.asset.collision.SweepMoveResult;
import com.example.asset.collision.SweptSphereMover;
import com.example.asset.collision.VerticalBodyState;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;

import java.util.List;

/**
 * Client-side zone collision facade backed by the unified {@link CollisionMap}.
 */
public final class ZoneCollisionSystem {

    private static final int MAX_FIND_ANY_FLOOR_TESTS = 1000;

    private final CollisionMap collisionMap;
    private final DynamicCollisionRegistry dynamicRegistry;
    private final SweptSphereMover sweptMover;

    public ZoneCollisionSystem(CollisionMap collisionMap) {
        this(collisionMap, new DynamicCollisionRegistry());
    }

    public ZoneCollisionSystem(CollisionMap collisionMap, DynamicCollisionRegistry dynamicRegistry) {
        this.collisionMap = collisionMap;
        this.dynamicRegistry = dynamicRegistry != null ? dynamicRegistry : new DynamicCollisionRegistry();
        this.sweptMover = new SweptSphereMover(collisionMap, this.dynamicRegistry);
    }

    public CollisionMap collisionMap() {
        return collisionMap;
    }

    public DynamicCollisionRegistry dynamicRegistry() {
        return dynamicRegistry;
    }

    /**
     * Finds the highest floor Y in native FFXI world space (-Y = Up, +Y = Down) at (worldX, worldZ)
     * by casting a ray downward (+Y) from (worldX, startY, worldZ).
     */
    public float findFloorY(float worldX, float worldZ, float startY) {
        if (collisionMap == null || !Float.isFinite(worldX) || !Float.isFinite(worldZ) || !Float.isFinite(startY)) {
            return Float.NaN;
        }
        return collisionMap.raycastFloor(new Vector3f(worldX, startY, worldZ), 0.0f, Float.POSITIVE_INFINITY, true)
                .map(hit -> hit.point().y())
                .orElse(Float.NaN);
    }

    /**
     * Returns the floor {@link CollisionTransform} beneath {@code (worldX, worldY, worldZ)}
     * (containing retail floor point-light indices and sub-area environment ID), or {@code null}.
     */
    public CollisionTransform findFloorTransform(float worldX, float worldY, float worldZ) {
        if (collisionMap == null || !Float.isFinite(worldX) || !Float.isFinite(worldY) || !Float.isFinite(worldZ)) {
            return null;
        }
        return collisionMap.findFloorTransform(new Vector3f(worldX, worldY, worldZ), 0.5f, 4.0f)
                .orElse(null);
    }

    public float findSpawnFloorY() {
        float y = findFloorY(0.0f, 0.0f, -2000.0f);
        if (Float.isFinite(y)) {
            return y;
        }

        float[] offsets = {-50.0f, 50.0f, -100.0f, 100.0f, -200.0f, 200.0f};
        for (float ox : offsets) {
            for (float oz : offsets) {
                y = findFloorY(ox, oz, -2000.0f);
                if (Float.isFinite(y)) {
                    return y;
                }
            }
        }
        return Float.NaN;
    }

    /** Returns {worldX, worldY, worldZ} for any floor found near zone center, or null. */
    public float[] findAnyFloor() {
        if (collisionMap == null) {
            return null;
        }
        int nx = collisionMap.totalCellsX();
        int nz = collisionMap.totalCellsZ();
        int cx = nx / 2;
        int cz = nz / 2;
        int maxRadius = Math.max(nx, nz) / 2 + 1;
        int tested = 0;

        for (int radius = 0; radius <= maxRadius && tested < MAX_FIND_ANY_FLOOR_TESTS; radius++) {
            float[] found = scanRingForFloor(cx, cz, radius, MAX_FIND_ANY_FLOOR_TESTS - tested);
            if (found != null) {
                return found;
            }
            tested += radius == 0 ? 1 : 8 * radius;
        }
        return null;
    }

    private float[] scanRingForFloor(int cx, int cz, int radius, int budget) {
        int checked = 0;
        for (int dz = -radius; dz <= radius && checked < budget; dz++) {
            for (int dx = -radius; dx <= radius && checked < budget; dx++) {
                if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) {
                    continue;
                }
                checked++;
                float[] hit = testBlockForFloor(cx + dx, cz + dz);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private float[] testBlockForFloor(int bx, int bz) {
        float[] ffxiXZ = collisionMap.getBlockCenterXZ(bx, bz);
        if (ffxiXZ == null) {
            return null;
        }
        float worldY = findFloorY(ffxiXZ[0], ffxiXZ[1], -2000.0f);
        return Float.isFinite(worldY) ? new float[]{ffxiXZ[0], worldY, ffxiXZ[1]} : null;
    }

    /**
     * Returns all pre-transformed world-space collision triangles in this zone.
     */
    public List<CollisionTriangle> getAllWorldTriangles() {
        return collisionMap == null ? List.of() : collisionMap.allWorldSpaceTriangles();
    }

    /**
     * Casts a 3D segment from {@code (x0, y0, z0)} to {@code (x1, y1, z1)} and returns the distance
     * to the closest intersecting collision triangle {@code >= minT}, or {@link Float#NaN} if clear.
     */
    public float raycastSegmentDistance(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float minT
    ) {
        if (collisionMap == null) {
            return Float.NaN;
        }
        return collisionMap.raycastSegment(
                new Vector3f(x0, y0, z0),
                new Vector3f(x1, y1, z1),
                minT,
                null
        ).map(RayHit::distance).orElse(Float.NaN);
    }

    /**
     * Casts a 3D segment from {@code (x0, y0, z0)} to {@code (x1, y1, z1)} against wall/barrier triangles
     * ({@link CollisionMap#isWallTriangle(CollisionTriangle)}) and returns the closest hit
     * distance {@code >= minT}, or {@link Float#NaN} if clear.
     */
    public float raycastWallDistance(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float minT
    ) {
        if (collisionMap == null) {
            return Float.NaN;
        }
        return collisionMap.raycastSegment(
                new Vector3f(x0, y0, z0),
                new Vector3f(x1, y1, z1),
                minT,
                CollisionMap::isWallTriangle
        ).map(RayHit::distance).orElse(Float.NaN);
    }

    public SweepMoveResult sweepMove(
            Vector3f from, Vector3f targetPos, float dtSeconds, VerticalBodyState bodyState) {
        return sweptMover.move(from, targetPos, dtSeconds, bodyState);
    }

    public SweepMoveResult sweepMove(
            Vector3f from,
            Vector3f targetPos,
            float dtSeconds,
            VerticalBodyState bodyState,
            float jumpImpulse
    ) {
        return sweptMover.move(from, targetPos, dtSeconds, bodyState, jumpImpulse);
    }

    /**
     * Queries the water surface height under {@code (worldX, worldY, worldZ)} when standing
     * on a type-9 water floor within 0.4m, or {@link Float#NaN} if not in water.
     */
    public float queryWaterSurface(float worldX, float worldY, float worldZ) {
        if (collisionMap == null || !Float.isFinite(worldX) || !Float.isFinite(worldY) || !Float.isFinite(worldZ)) {
            return Float.NaN;
        }
        return SweptSphereMover.queryWaterSurface(collisionMap, new Vector3f(worldX, worldY, worldZ))
                .orElse(Float.NaN);
    }

    /**
     * Casts a camera-visibility segment skipping {@code cam_pass} triangles and open doors.
     */
    public float raycastCameraSegment(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float minT
    ) {
        if (collisionMap == null) {
            return Float.NaN;
        }
        return collisionMap.raycastCameraSegment(
                new Vector3f(x0, y0, z0),
                new Vector3f(x1, y1, z1),
                minT,
                dynamicRegistry
        ).map(RayHit::distance).orElse(Float.NaN);
    }

    /**
     * Sphere-casts a camera segment by sampling center + 4 radial offset rays of {@code radius},
     * skipping {@code cam_pass} triangles and open doors.
     */
    public float sphereCastCamera(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float radius,
            float minT
    ) {
        if (collisionMap == null || !Float.isFinite(radius) || radius < 0.0f) {
            return Float.NaN;
        }
        float best = raycastCameraSegment(x0, y0, z0, x1, y1, z1, minT);
        if (radius <= 1e-4f) {
            return best;
        }
        Vector3f start = new Vector3f(x0, y0, z0);
        Vector3f dir = new Vector3f(x1 - x0, y1 - y0, z1 - z0).normalize();
        Vector3f refUp = Math.abs(dir.y()) > 0.95f ? Vector3f.Z : Vector3f.UP;
        Vector3f right = dir.cross(refUp).normalize().mul(radius);
        Vector3f up = right.cross(dir).normalize().mul(radius);

        Vector3f[] offsets = {right, right.mul(-1.0f), up, up.mul(-1.0f)};
        for (Vector3f off : offsets) {
            Vector3f s = start.add(off);
            Vector3f e = new Vector3f(x1, y1, z1).add(off);
            float dist = raycastCameraSegment(s.x(), s.y(), s.z(), e.x(), e.y(), e.z(), minT);
            if (Float.isFinite(dist) && (!Float.isFinite(best) || dist < best)) {
                best = dist;
            }
        }
        return best;
    }
}

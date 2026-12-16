package catalyst.sim.collision;


import catalyst.sim.geometry.TriFlags;
import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionObjectGroup;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 2D spatial collision grid for efficient broadphase collision querying and raycasting.
 */
public final class CollisionMap {

    /** Maximum absolute normal Y for a triangle to be treated as a steep geometric wall. */
    public static final float WALL_NORMAL_Y_MAX = 0.3f;

    private final int numBlocksWide;
    private final int numBlocksLong;
    final int blockWidth;
    final int blockLength;
    final int subBlocksX;
    final int subBlocksZ;
    private final CollisionObjectGroup[][] grid;

    public CollisionMap(
            int numBlocksWide,
            int numBlocksLong,
            int blockWidth,
            int blockLength,
            int subBlocksX,
            int subBlocksZ,
            CollisionObjectGroup[][] grid
    ) {
        this.numBlocksWide = Math.max(0, numBlocksWide);
        this.numBlocksLong = Math.max(0, numBlocksLong);
        this.blockWidth = blockWidth;
        this.blockLength = blockLength;
        // Clamp degenerate sub-block counts to 1 to avoid division by zero.
        this.subBlocksX = Math.max(1, subBlocksX);
        this.subBlocksZ = Math.max(1, subBlocksZ);
        this.grid = grid;
    }

    public int numBlocksWide() {
        return numBlocksWide;
    }

    public int numBlocksLong() {
        return numBlocksLong;
    }

    public int totalCellsX() {
        return numBlocksWide * subBlocksX;
    }

    public int totalCellsZ() {
        return numBlocksLong * subBlocksZ;
    }

    public int[] positionToBlock(Vector3f position) {
        if (position == null) {
            return new int[]{-1, -1};
        }
        return positionToBlock(position.x(), position.z());
    }

    public int[] positionToBlock(float ffxiX, float ffxiZ) {
        if (!Float.isFinite(ffxiX) || !Float.isFinite(ffxiZ)) {
            return new int[]{-1, -1};
        }
        float cellWidth = blockWidth / (float) subBlocksX;
        float cellLength = blockLength / (float) subBlocksZ;
        if (!(cellWidth > 0.0f) || !(cellLength > 0.0f)) {
            return new int[]{-1, -1};
        }

        float halfMapWidth = blockWidth * numBlocksWide / 2.0f;
        float positiveX = ffxiX + halfMapWidth;
        int xBlock = (int) Math.floor(positiveX / cellWidth);

        float halfMapLength = blockLength * numBlocksLong / 2.0f;
        float positiveZ = ffxiZ + halfMapLength;
        int zBlock = (int) Math.floor(positiveZ / cellLength);

        return new int[]{xBlock, zBlock};
    }

    /**
     * Returns {@code (ffxiX, ffxiZ)} of the center of sub-block cell {@code (xBlock, zBlock)}
     * in FFXI world space, or {@code null} if out of bounds or grid cell dimensions are non-positive.
     */
    public float[] getBlockCenterXZ(int xBlock, int zBlock) {
        if (xBlock < 0 || xBlock >= totalCellsX() || zBlock < 0 || zBlock >= totalCellsZ()) {
            return null;
        }
        float cellWidth = blockWidth / (float) subBlocksX;
        float cellLength = blockLength / (float) subBlocksZ;
        if (!(cellWidth > 0.0f) || !(cellLength > 0.0f)) {
            return null;
        }
        float halfMapWidth = blockWidth * numBlocksWide / 2.0f;
        float halfMapLength = blockLength * numBlocksLong / 2.0f;
        float fx = xBlock * cellWidth - halfMapWidth + cellWidth * 0.5f;
        float fz = zBlock * cellLength - halfMapLength + cellLength * 0.5f;
        return new float[]{fx, fz};
    }

    public CollisionObjectGroup getGroup(int xBlock, int zBlock) {
        if (grid == null || zBlock < 0 || zBlock >= totalCellsZ() || zBlock >= grid.length) {
            return null;
        }
        CollisionObjectGroup[] row = grid[zBlock];
        if (row == null || xBlock < 0 || xBlock >= totalCellsX() || xBlock >= row.length) {
            return null;
        }
        return row[xBlock];
    }

    public List<CollisionObjectGroup> getNearbyGroups(Vector3f position, int maxSteps) {
        if (grid == null || position == null || !Float.isFinite(position.x()) || !Float.isFinite(position.z())
                || maxSteps < 0 || blockWidth <= 0 || blockLength <= 0) {
            return List.of();
        }
        int[] block = positionToBlock(position);
        int bx = block[0];
        int bz = block[1];

        List<CollisionObjectGroup> result = new ArrayList<>();
        Set<CollisionObjectGroup> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        for (int z = -maxSteps; z <= maxSteps; z++) {
            for (int x = -maxSteps; x <= maxSteps; x++) {
                CollisionObjectGroup group = getGroup(bx + x, bz + z);
                if (group != null && visited.add(group)) {
                    result.add(group);
                }
            }
        }
        return result;
    }

    /**
     * Collects unique collision objects along the horizontal segment from {@code (x0, z0)} to {@code (x1, z1)}
     * by sampling each cell's 3x3 neighborhood.
     */
    public List<CollisionObject> getObjectsAlongSegment(float x0, float z0, float x1, float z1) {
        if (grid == null || !Float.isFinite(x0) || !Float.isFinite(z0)
                || !Float.isFinite(x1) || !Float.isFinite(z1)
                || blockWidth <= 0 || blockLength <= 0) {
            return List.of();
        }
        return CollisionMapSpatialIndex.collectObjectsAlongSegment(this, x0, z0, x1, z1);
    }

    /**
     * Returns all unique collision objects placed in this zone collision map, preserving grid encounter order.
     */
    public List<CollisionObject> allObjects() {
        return CollisionMapSpatialIndex.collectAllObjects(this, grid);
    }

    public List<CollisionTriangle> allWorldSpaceTriangles() {
        List<CollisionTriangle> allTriangles = new ArrayList<>();
        for (CollisionObject obj : allObjects()) {
            allTriangles.addAll(obj.worldSpaceTriangles());
        }
        return Collections.unmodifiableList(allTriangles);
    }

    /**
     * Casts a downward ray (+Y) at (position.x, position.y - rayHeightOffset, position.z) to find
     * the floor height beneath the position in native FFXI coordinates (-Y = Up, +Y = Down).
     */
    public Optional<RayHit> raycastFloor(
            Vector3f position,
            float rayHeightOffset,
            float maxDistance,
            boolean ignoreWalls
    ) {
        if (grid == null) {
            return Optional.empty();
        }
        return CollisionMapQueries.raycastFloor(this, position, rayHeightOffset, maxDistance, ignoreWalls)
                .map(CollisionMapQueries.FloorHitResult::hit);
    }

    /**
     * Casts a downward floor ray matching {@link #raycastFloor(Vector3f, float, float, boolean)} and
     * returns the {@link CollisionTransform} attached to the closest non-wall floor triangle hit.
     */
    public Optional<CollisionTransform> findFloorTransform(
            Vector3f position,
            float rayHeightOffset,
            float maxDistance
    ) {
        if (grid == null) {
            return Optional.empty();
        }
        return CollisionMapQueries.raycastFloor(this, position, rayHeightOffset, maxDistance, true)
                .map(CollisionMapQueries.FloorHitResult::transform);
    }

    /**
     * Returns whether a collision triangle represents an impassable wall/barrier
     * (either flagged with {@code TriFlags.isHitWall()} or steeper than {@link #WALL_NORMAL_Y_MAX}).
     */
    public static boolean isWallTriangle(CollisionTriangle tri) {
        return tri != null && (tri.flags().isHitWall() || Math.abs(tri.normal().y()) < WALL_NORMAL_Y_MAX);
    }

    /**
     * Casts a ray along a 3D line segment between start and end to detect obstacle/wall collisions.
     */
    public Optional<RayHit> raycastSegment(Vector3f start, Vector3f end, boolean wallsOnly) {
        return raycastSegment(start, end, 0.0f, wallsOnly ? CollisionMap::isWallTriangle : null);
    }

    /**
     * Casts a ray along a 3D line segment between {@code start} and {@code end}, returning the closest
     * intersection whose distance from {@code start} is {@code >= minDistance}.
     */
    public Optional<RayHit> raycastSegment(
            Vector3f start,
            Vector3f end,
            float minDistance,
            Predicate<CollisionTriangle> triangleFilter
    ) {
        if (grid == null) {
            return Optional.empty();
        }
        return CollisionMapSegmentRaycaster.raycastSegment(this, start, end, minDistance, triangleFilter);
    }

    /**
     * Casts a camera-visibility ray along {@code start} to {@code end}, skipping triangles marked
     * {@code isCameraPassThrough} and respecting open/closed door volumes in {@code dynamicRegistry}.
     */
    public Optional<RayHit> raycastCameraSegment(
            Vector3f start,
            Vector3f end,
            float minDistance,
            DynamicCollisionRegistry dynamicRegistry
    ) {
        if (grid == null) {
            return Optional.empty();
        }
        return CollisionMapSegmentRaycaster.raycastCameraSegment(this, start, end, minDistance, dynamicRegistry);
    }
}

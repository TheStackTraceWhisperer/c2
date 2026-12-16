package catalyst.sim.collision;


import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionObjectGroup;
import catalyst.sim.geometry.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Spatial grid object collection helpers for {@link CollisionMap}.
 */
final class CollisionMapSpatialIndex {

    private CollisionMapSpatialIndex() {
    }

    static List<CollisionObject> collectObjectsAlongSegment(
            CollisionMap map, float x0, float z0, float x1, float z1) {
        float cellW = map.blockWidth / (float) map.subBlocksX;
        float cellL = map.blockLength / (float) map.subBlocksZ;
        float minCell = (cellW > 0.0f && cellL > 0.0f) ? Math.min(cellW, cellL) : 4.0f;
        float stepSize = Math.max(1.0f, minCell * 0.5f);

        float dx = x1 - x0;
        float dz = z1 - z0;
        float len = (float) Math.hypot(dx, dz);
        int steps = len > 1e-4f ? Math.max(1, Math.min(128, (int) Math.ceil(len / stepSize))) : 1;

        Set<CollisionObject> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<CollisionObject> result = new ArrayList<>();
        for (int s = 0; s <= steps; s++) {
            float t = (float) s / (float) steps;
            List<CollisionObjectGroup> groups = map.getNearbyGroups(
                    new Vector3f(x0 + dx * t, 0.0f, z0 + dz * t), 1);
            addUniqueObjects(groups, seen, result);
        }
        return result;
    }

    private static void addUniqueObjects(
            List<CollisionObjectGroup> groups,
            Set<CollisionObject> seen,
            List<CollisionObject> result) {
        for (CollisionObjectGroup group : groups) {
            for (CollisionObject obj : group.collisionObjects()) {
                if (obj != null && seen.add(obj)) {
                    result.add(obj);
                }
            }
        }
    }

    static List<CollisionObject> collectAllObjects(CollisionMap map, CollisionObjectGroup[][] grid) {
        if (grid == null) {
            return List.of();
        }
        Set<CollisionObject> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<CollisionObject> result = new ArrayList<>();
        int maxZ = Math.min(map.totalCellsZ(), grid.length);
        for (int z = 0; z < maxZ; z++) {
            collectRowObjects(map, grid[z], seen, result);
        }
        return Collections.unmodifiableList(result);
    }

    private static void collectRowObjects(
            CollisionMap map,
            CollisionObjectGroup[] row,
            Set<CollisionObject> seen,
            List<CollisionObject> result) {
        if (row == null) {
            return;
        }
        int maxX = Math.min(map.totalCellsX(), row.length);
        for (int x = 0; x < maxX; x++) {
            CollisionObjectGroup group = row[x];
            if (group == null) {
                continue;
            }
            for (CollisionObject obj : group.collisionObjects()) {
                if (obj != null && seen.add(obj)) {
                    result.add(obj);
                }
            }
        }
    }
}

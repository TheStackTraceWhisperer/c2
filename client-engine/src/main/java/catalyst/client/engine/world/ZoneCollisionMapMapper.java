package catalyst.client.engine.world;

import catalyst.dat.model.RawCollisionObject;
import catalyst.dat.model.RawCollisionObjectGroup;
import catalyst.dat.model.ZoneCollisionData;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.CollisionMapBuilder;
import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.geometry.CollisionTriangle;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts parsed raw {@link ZoneCollisionData} into immutable {@link CollisionMap} structures.
 */
final class ZoneCollisionMapMapper {

    private ZoneCollisionMapMapper() {
    }

    static CollisionMap toCollisionMap(ZoneCollisionData data) {
        if (data == null) {
            return null;
        }
        CollisionMapBuilder builder = new CollisionMapBuilder(
                data.numBlocksWide(), data.numBlocksLong(),
                data.blockWidth(), data.blockLength(),
                data.subBlocksX(), data.subBlocksZ());
        RawCollisionObjectGroup[][] grid = data.grid();
        if (grid != null) {
            populateGridCells(grid, builder);
        }
        return builder.build();
    }

    private static void populateGridCells(RawCollisionObjectGroup[][] grid, CollisionMapBuilder builder) {
        int rowLimit = Math.min(grid.length, builder.rows());
        for (int rowIdx = 0; rowIdx < rowLimit; rowIdx++) {
            RawCollisionObjectGroup[] row = grid[rowIdx];
            if (row == null) {
                continue;
            }
            int colLimit = Math.min(row.length, builder.cols());
            for (int colIdx = 0; colIdx < colLimit; colIdx++) {
                RawCollisionObjectGroup group = row[colIdx];
                if (group != null) {
                    builder.setCell(rowIdx, colIdx, group.fileOffset(), mapGroupObjects(group, builder));
                }
            }
        }
    }

    private static List<CollisionObject> mapGroupObjects(RawCollisionObjectGroup group, CollisionMapBuilder builder) {
        List<RawCollisionObject> rawObjects = group.collisionObjects();
        List<CollisionObject> result = new ArrayList<>(rawObjects.size());
        for (RawCollisionObject rawObj : rawObjects) {
            var rawMesh = rawObj.mesh();
            var rawXf = rawObj.transform();
            result.add(builder.internObject(
                    rawObj.fileOffset(),
                    rawMesh.fileOffset(),
                    () -> rawMesh.triangles().stream()
                            .map(tri -> CollisionTriangle.ofRaw(
                                    tri.v0x(), tri.v0y(), tri.v0z(),
                                    tri.v1x(), tri.v1y(), tri.v1z(),
                                    tri.v2x(), tri.v2y(), tri.v2z(),
                                    tri.nx(), tri.ny(), tri.nz(),
                                    tri.triFlags(), tri.terrainIndex()))
                            .toList(),
                    rawXf.fileOffset(),
                    () -> CollisionTransform.ofRaw(
                            rawXf.fileOffset(), rawXf.toWorldSpace16(), rawXf.toCollisionSpace16(),
                            rawXf.mapId(), rawXf.miscFlags(), rawXf.subAreaLinkId(),
                            rawXf.lightIndicesPacked(), rawXf.environmentId(),
                            rawXf.yMin(), rawXf.yMax())));
        }
        return result;
    }
}

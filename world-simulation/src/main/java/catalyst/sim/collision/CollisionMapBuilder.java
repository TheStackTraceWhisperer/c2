package catalyst.sim.collision;

import catalyst.sim.geometry.CollisionTriangle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Deduplicating builder for constructing immutable {@link CollisionMap} instances from parsed collision data.
 */
public final class CollisionMapBuilder {

    private final int numBlocksWide;
    private final int numBlocksLong;
    private final int blockWidth;
    private final int blockLength;
    private final int subBlocksX;
    private final int subBlocksZ;
    private final CollisionObjectGroup[][] grid;
    private final Map<Integer, CollisionMesh> meshesByOffset = new HashMap<>();
    private final Map<Integer, CollisionTransform> transformsByOffset = new HashMap<>();
    private final Map<Integer, CollisionObjectGroup> groupsByOffset = new HashMap<>();

    public CollisionMapBuilder(
            int numBlocksWide,
            int numBlocksLong,
            int blockWidth,
            int blockLength,
            int subBlocksX,
            int subBlocksZ
    ) {
        this.numBlocksWide = Math.max(0, numBlocksWide);
        this.numBlocksLong = Math.max(0, numBlocksLong);
        this.blockWidth = blockWidth;
        this.blockLength = blockLength;
        this.subBlocksX = Math.max(1, subBlocksX);
        this.subBlocksZ = Math.max(1, subBlocksZ);
        int rows = this.numBlocksLong * this.subBlocksZ;
        int cols = this.numBlocksWide * this.subBlocksX;
        this.grid = new CollisionObjectGroup[rows][cols];
    }

    public int rows() {
        return grid.length;
    }

    public int cols() {
        return grid.length == 0 ? 0 : grid[0].length;
    }

    public CollisionMesh internMesh(int fileOffset, Supplier<List<CollisionTriangle>> trianglesSupplier) {
        return meshesByOffset.computeIfAbsent(fileOffset,
                off -> CollisionMesh.ofTriangles(off, trianglesSupplier.get()));
    }

    public CollisionTransform internTransform(int fileOffset, Supplier<CollisionTransform> transformSupplier) {
        return transformsByOffset.computeIfAbsent(fileOffset, ignored -> transformSupplier.get());
    }

    public CollisionObject internObject(
            int fileOffset,
            int meshOffset,
            Supplier<List<CollisionTriangle>> trianglesSupplier,
            int transformOffset,
            Supplier<CollisionTransform> transformSupplier
    ) {
        CollisionMesh mesh = internMesh(meshOffset, trianglesSupplier);
        CollisionTransform transform = internTransform(transformOffset, transformSupplier);
        return new CollisionObject(fileOffset, mesh, transform);
    }

    public void setCell(int row, int col, int groupOffset, List<CollisionObject> objects) {
        if (row < 0 || row >= grid.length || col < 0 || col >= grid[row].length) {
            return;
        }
        grid[row][col] = groupsByOffset.computeIfAbsent(
                groupOffset, off -> new CollisionObjectGroup(off, objects));
    }

    public CollisionMap build() {
        return new CollisionMap(numBlocksWide, numBlocksLong, blockWidth, blockLength, subBlocksX, subBlocksZ, grid);
    }
}

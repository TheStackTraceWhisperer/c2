package catalyst.sim.collision;


import catalyst.sim.collision.CollisionMesh;
import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionObjectGroup;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.ZoneCollisionSystem;
import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.Matrix4f;
import catalyst.sim.geometry.TerrainType;
import catalyst.sim.geometry.TriFlags;
import catalyst.sim.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.data.Offset.offset;

class CollisionMapTest {

    private static CollisionObject obj(float tx) {
        return obj(0, List.of(new CollisionTriangle(
                new Vector3f(0f, 0f, 0f),
                new Vector3f(1f, 0f, 0f),
                new Vector3f(0f, 1f, 0f),
                new Vector3f(0f, 0f, 1f),
                new TriFlags(0),
                TerrainType.STONE
        )), tx);
    }

    private static CollisionObject obj(int fileOffset, List<CollisionTriangle> triangles, float tx) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : triangles) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(fileOffset, triangles, bbox.build());
        Matrix4f toWorld = Matrix4f.translation(tx, 0f, 0f);
        Matrix4f toLocal = Matrix4f.translation(-tx, 0f, 0f);
        CollisionTransform transform = new CollisionTransform(fileOffset, toWorld, toLocal, 0, 0, null, 0, "");
        return new CollisionObject(fileOffset, mesh, transform);
    }

    @Test
    void allObjectsDeduplicatesSameInstanceAcrossMultipleCellsPreservingOrder() {
        CollisionObject shared = obj(10f);
        CollisionObject second = obj(20f);
        CollisionObjectGroup g0 = new CollisionObjectGroup(1, List.of(shared, second));
        CollisionObjectGroup g1 = new CollisionObjectGroup(2, List.of(shared));
        CollisionObjectGroup[][] grid = {{g0, g1}, {g1, null}};

        CollisionMap map = new CollisionMap(2, 2, 4, 4, 1, 1, grid);

        assertThat(map.allObjects()).containsExactly(shared, second);
    }

    @Test
    void allObjectsKeepsDistinctInstancesWithIdenticalDataAndZeroFileOffset() {
        CollisionObject a = obj(5f);
        CollisionObject b = obj(5f);
        assertThat(a).isNotSameAs(b);
        CollisionObjectGroup g = new CollisionObjectGroup(0, List.of(a, b, a));
        CollisionObjectGroup[][] grid = {{g}};

        CollisionMap map = new CollisionMap(1, 1, 4, 4, 1, 1, grid);

        List<CollisionObject> all = map.allObjects();
        assertThat(all).hasSize(2);
        assertThat(all.get(0)).isSameAs(a);
        assertThat(all.get(1)).isSameAs(b);
        assertThat(map.allWorldSpaceTriangles()).hasSize(2);
    }

    @Test
    void zeroSubBlocksAndNullGridDoNotDivideByZeroOrThrow() {
        CollisionObject o = obj(1f);
        CollisionObjectGroup g = new CollisionObjectGroup(1, List.of(o));
        CollisionObjectGroup[][] grid = {{g, null}, null};

        // subBlocksX == 0 and subBlocksZ == 0 happen when blockWidth / 4 == 0
        CollisionMap map = new CollisionMap(2, 2, 2, 2, 0, 0, grid);
        assertThat(map.totalCellsX()).isEqualTo(2);
        assertThat(map.totalCellsZ()).isEqualTo(2);
        assertThat(map.allObjects()).containsExactly(o);
        assertThat(map.getNearbyGroups(Vector3f.ZERO, 1)).containsExactly(g);
        assertThat(map.getBlockCenterXZ(0, 0)).containsExactly(-1f, -1f);
        assertThat(map.getBlockCenterXZ(-1, 0)).isNull();
        assertThat(map.getBlockCenterXZ(2, 0)).isNull();

        CollisionMap empty = new CollisionMap(0, 0, 0, 0, 0, 0, null);
        assertThatCode(() -> {
            assertThat(empty.allObjects()).isEmpty();
            assertThat(empty.allWorldSpaceTriangles()).isEmpty();
            assertThat(empty.getNearbyGroups(Vector3f.ZERO, 1)).isEmpty();
            assertThat(empty.getObjectsAlongSegment(0f, 0f, 10f, 10f)).isEmpty();
            assertThat(empty.getBlockCenterXZ(0, 0)).isNull();
            assertThat(empty.raycastFloor(Vector3f.ZERO, 2.0f, 50.0f, true)).isEmpty();
            assertThat(empty.raycastSegment(Vector3f.ZERO, new Vector3f(10f, 0f, 0f), true)).isEmpty();
        }).doesNotThrowAnyException();
    }

    @Test
    void getObjectsAlongSegmentCollectsObjectsAcrossMultipleCellsWithoutDuplicates() {
        CollisionObject shared = obj(1f);
        CollisionObject endOnly = obj(2f);
        CollisionObjectGroup cellStart = new CollisionObjectGroup(1, List.of(shared));
        CollisionObjectGroup cellEnd = new CollisionObjectGroup(2, List.of(shared, endOnly));
        CollisionObjectGroup[][] grid = new CollisionObjectGroup[1][8];
        grid[0][0] = cellStart;
        grid[0][7] = cellEnd;

        CollisionMap map = new CollisionMap(8, 1, 10, 10, 1, 1, grid);

        List<CollisionObject> collected = map.getObjectsAlongSegment(-35f, 0f, 35f, 0f);
        assertThat(collected).containsExactly(shared, endOnly);
    }

    @Test
    void raycastSegmentRespectsMinDistanceAndTriangleFilter() {
        // Geometrically valid 37-degree walkable ramp passing through (1, 0, 0) with normal (-0.6, -0.8, 0), TriFlags(0)
        List<CollisionTriangle> rampTris = List.of(
                new CollisionTriangle(
                        new Vector3f(-3f, 3f, -5f),
                        new Vector3f(5f, -3f, -5f),
                        new Vector3f(5f, -3f, 5f),
                        new Vector3f(-0.6f, -0.8f, 0f),
                        new TriFlags(0),
                        TerrainType.STONE
                ),
                new CollisionTriangle(
                        new Vector3f(-3f, 3f, -5f),
                        new Vector3f(5f, -3f, 5f),
                        new Vector3f(-3f, 3f, 5f),
                        new Vector3f(-0.6f, -0.8f, 0f),
                        new TriFlags(0),
                        TerrainType.STONE
                )
        );
        // Near geometric vertical wall at x = 2 (no TriFlags wall bit, |normal.y| < 0.3)
        List<CollisionTriangle> nearTris = List.of(
                new CollisionTriangle(
                        new Vector3f(2f, -5f, -5f),
                        new Vector3f(2f, 5f, -5f),
                        new Vector3f(2f, 5f, 5f),
                        new Vector3f(-1f, 0f, 0f),
                        new TriFlags(0),
                        TerrainType.STONE
                )
        );
        // Far TriFlags(0x40) barrier passing through (25, 0, 0) with shallow normal (-0.6, -0.8, 0) (caught via isHitWall flag)
        List<CollisionTriangle> farTris = List.of(
                new CollisionTriangle(
                        new Vector3f(21f, 3f, -5f),
                        new Vector3f(29f, -3f, -5f),
                        new Vector3f(29f, -3f, 5f),
                        new Vector3f(-0.6f, -0.8f, 0f),
                        new TriFlags(0x40),
                        TerrainType.STONE
                ),
                new CollisionTriangle(
                        new Vector3f(21f, 3f, -5f),
                        new Vector3f(29f, -3f, 5f),
                        new Vector3f(21f, 3f, 5f),
                        new Vector3f(-0.6f, -0.8f, 0f),
                        new TriFlags(0x40),
                        TerrainType.STONE
                )
        );
        CollisionObject rampObj = obj(1, rampTris, 0f);
        CollisionObject nearObj = obj(2, nearTris, 0f);
        CollisionObject farObj = obj(3, farTris, 0f);

        CollisionObjectGroup[][] grid = new CollisionObjectGroup[1][8];
        grid[0][4] = new CollisionObjectGroup(1, List.of(rampObj, nearObj)); // x in [0, 10]
        grid[0][6] = new CollisionObjectGroup(2, List.of(farObj));           // x in [20, 30]
        CollisionMap map = new CollisionMap(8, 1, 10, 10, 1, 1, grid);

        Vector3f start = new Vector3f(0f, 0f, 0f);
        Vector3f end = new Vector3f(30f, 0f, 0f);

        // wallsOnly=true skips walkable ramp (x=1) and catches steep geometric wall (x=2) consistently with ZoneCollisionSystem
        Optional<RayHit> wallHit = map.raycastSegment(start, end, true);
        assertThat(wallHit).isPresent();
        assertThat(wallHit.get().distance()).isCloseTo(2.0f, offset(0.001f));

        // wallsOnly=true with custom predicate matching only TriFlags.isHitWall() hits far tagged barrier (x=25)
        Optional<RayHit> taggedHit = map.raycastSegment(start, end, 0.0f, tri -> tri.flags().isHitWall());
        assertThat(taggedHit).isPresent();
        assertThat(taggedHit.get().distance()).isCloseTo(25.0f, offset(0.001f));

        // minDistance=5.0 skips ramp (x=1) and near wall (x=2), hitting far barrier (x=25)
        Optional<RayHit> skippedNearHit = map.raycastSegment(start, end, 5.0f, CollisionMap::isWallTriangle);
        assertThat(skippedNearHit).isPresent();
        assertThat(skippedNearHit.get().distance()).isCloseTo(25.0f, offset(0.001f));
    }

    @Test
    void positionToBlockUsesFloorForNegativeCoordinatesBeyondMapEdge() {
        // 4 blocks x 10m = 40m wide -> halfMapWidth = 20m -> cell 0 covers [-20, -10)
        CollisionObjectGroup[][] grid = new CollisionObjectGroup[4][4];
        CollisionObjectGroup corner = new CollisionObjectGroup(1, List.of(obj(0f)));
        grid[0][0] = corner;
        CollisionMap map = new CollisionMap(4, 4, 10, 10, 1, 1, grid);

        // Slightly inside negative boundary: positiveX = 0.5 -> cell 0
        assertThat(map.positionToBlock(-19.5f, -19.5f)).containsExactly(0, 0);
        // Slightly outside negative boundary: positiveX = -0.5 -> must floor to -1 (not truncate to 0!)
        assertThat(map.positionToBlock(-20.5f, -20.5f)).containsExactly(-1, -1);
        assertThat(map.getGroup(-1, 0)).isNull();
        assertThat(map.getGroup(0, -1)).isNull();
    }

    @Test
    void raycastFloorHandlesLongDropsOf256MetersAndBeyond() {
        List<CollisionTriangle> floorTris = List.of(
                new CollisionTriangle(
                        new Vector3f(-20f, 0f, -20f),
                        new Vector3f(20f, 0f, -20f),
                        new Vector3f(20f, 0f, 20f),
                        Vector3f.UP,
                        new TriFlags(0),
                        TerrainType.STONE
                ),
                new CollisionTriangle(
                        new Vector3f(-20f, 0f, -20f),
                        new Vector3f(20f, 0f, 20f),
                        new Vector3f(-20f, 0f, 20f),
                        Vector3f.UP,
                        new TriFlags(0),
                        TerrainType.STONE
                )
        );
        CollisionObject floorObj = obj(1, floorTris, 0f);
        CollisionObjectGroup[][] grid = {{new CollisionObjectGroup(1, List.of(floorObj))}};
        CollisionMap map = new CollisionMap(1, 1, 64, 64, 1, 1, grid);

        // 256m drop from y = -254.8 with 1.2m offset -> exact distance 256.0m hits floor
        Optional<RayHit> hit256 = map.raycastFloor(new Vector3f(0f, -254.8f, 0f), 1.2f, 256.0f, true);
        assertThat(hit256).isPresent();
        assertThat(hit256.get().point().y()).isCloseTo(0.0f, offset(0.001f));
        assertThat(hit256.get().distance()).isCloseTo(256.0f, offset(0.001f));

        // 300m drop misses with 256m cap, hits with 350m cap
        assertThat(map.raycastFloor(new Vector3f(0f, -300.0f, 0f), 0.0f, 256.0f, true)).isEmpty();
        Optional<RayHit> hit300 = map.raycastFloor(new Vector3f(0f, -300.0f, 0f), 0.0f, 350.0f, true);
        assertThat(hit300).isPresent();
        assertThat(hit300.get().point().y()).isCloseTo(0.0f, offset(0.001f));
    }

    @Test
    void raycastFloorSupportsUnboundedMaxDistanceAndRejectsDegenerateTriangles() {
        List<CollisionTriangle> tris = List.of(
                // Degenerate zero-area triangle at y = -100 should never intercept
                new CollisionTriangle(
                        new Vector3f(0f, -100f, 0f),
                        new Vector3f(0f, -100f, 0f),
                        new Vector3f(0f, -100f, 0f),
                        Vector3f.UP,
                        new TriFlags(0),
                        TerrainType.GRASS
                ),
                // Valid floor at y = 12.5
                new CollisionTriangle(
                        new Vector3f(-10f, 12.5f, -10f),
                        new Vector3f(10f, 12.5f, -10f),
                        new Vector3f(10f, 12.5f, 10f),
                        Vector3f.UP,
                        new TriFlags(0),
                        TerrainType.GRASS
                ),
                new CollisionTriangle(
                        new Vector3f(-10f, 12.5f, -10f),
                        new Vector3f(10f, 12.5f, 10f),
                        new Vector3f(-10f, 12.5f, 10f),
                        Vector3f.UP,
                        new TriFlags(0),
                        TerrainType.GRASS
                )
        );
        CollisionObject floorObj = obj(1, tris, 0f);
        CollisionObjectGroup[][] grid = {{new CollisionObjectGroup(1, List.of(floorObj))}};
        CollisionMap map = new CollisionMap(1, 1, 64, 64, 1, 1, grid);

        Optional<RayHit> hit = map.raycastFloor(new Vector3f(0f, -2000f, 0f), 0.0f, Float.POSITIVE_INFINITY, true);
        assertThat(hit).isPresent();
        assertThat(hit.get().point().y()).isCloseTo(12.5f, offset(0.001f));
    }

    @Test
    void raycastCameraSegmentSkipsCamPassAndRespectsOpenDoors() {
        List<CollisionTriangle> camPassWall = List.of(
                new CollisionTriangle(
                        new Vector3f(2f, -5f, -5f),
                        new Vector3f(2f, 5f, -5f),
                        new Vector3f(2f, 5f, 5f),
                        new Vector3f(-1f, 0f, 0f),
                        new TriFlags(0x40),
                        TerrainType.STONE
                )
        );
        BoundingBox bbox = new BoundingBox(new Vector3f(2f, -5f, -5f), new Vector3f(2f, 5f, 5f));
        CollisionMesh mesh = new CollisionMesh(1, camPassWall, bbox);
        CollisionTransform xf = new CollisionTransform(1, new Matrix4f(), new Matrix4f(), 0, 0x1, null, 0, "");
        CollisionObject obj = new CollisionObject(1, mesh, xf);
        CollisionObjectGroup[][] grid = {{new CollisionObjectGroup(1, List.of(obj))}};
        CollisionMap map = new CollisionMap(1, 1, 64, 64, 1, 1, grid);

        DynamicCollisionRegistry registry = new DynamicCollisionRegistry();
        registry.registerDoor("_d01", new Vector3f(4f, 0f, 0f), new Vector3f(0.4f, 4f, 4f), 0f, true);

        // cam_pass wall at x=2 is skipped; closed door at x=4 is hit (x=3.8)
        Optional<RayHit> closedHit = map.raycastCameraSegment(
                new Vector3f(0f, 0f, 0f), new Vector3f(10f, 0f, 0f), 0.0f, registry);
        assertThat(closedHit).isPresent();
        assertThat(closedHit.get().distance()).isCloseTo(3.8f, offset(0.05f));

        // Open door at x=4 is skipped -> clear ray
        registry.setDoorOpen("_d01", true);
        Optional<RayHit> openHit = map.raycastCameraSegment(
                new Vector3f(0f, 0f, 0f), new Vector3f(10f, 0f, 0f), 0.0f, registry);
        assertThat(openHit).isEmpty();
    }
}

package catalyst.sim.movement;


import catalyst.sim.collision.CollisionMesh;
import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionObjectGroup;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.DynamicCollisionRegistry;
import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.Matrix4f;
import catalyst.sim.geometry.TerrainType;
import catalyst.sim.geometry.TriFlags;
import catalyst.sim.geometry.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class SweptSphereMoverTest {

    private static CollisionMap mapOf(List<CollisionTriangle> tris) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : tris) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(0, tris, bbox.build());
        CollisionTransform xf = new CollisionTransform(0, new Matrix4f(), new Matrix4f(), 0, 0, null, 0, "");
        CollisionObject obj = new CollisionObject(0, mesh, xf);
        CollisionObjectGroup group = new CollisionObjectGroup(0, List.of(obj));
        CollisionObjectGroup[][] grid = {{group}};
        return new CollisionMap(1, 1, 100, 100, 1, 1, grid);
    }

    private static List<CollisionTriangle> flatFloor(float y) {
        return List.of(
                new CollisionTriangle(
                        new Vector3f(-40f, y, -40f),
                        new Vector3f(40f, y, -40f),
                        new Vector3f(40f, y, 40f),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
                new CollisionTriangle(
                        new Vector3f(-40f, y, -40f),
                        new Vector3f(40f, y, 40f),
                        new Vector3f(-40f, y, 40f),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE)
        );
    }

    @Test
    void diagonalMoveIntoWallSlidesAlongWallTangent() {
        List<CollisionTriangle> tris = new java.util.ArrayList<>(flatFloor(0f));
        tris.add(new CollisionTriangle(
                new Vector3f(2f, -3f, -10f), new Vector3f(2f, 1f, -10f), new Vector3f(2f, 1f, 10f),
                new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE));
        tris.add(new CollisionTriangle(
                new Vector3f(2f, -3f, -10f), new Vector3f(2f, 1f, 10f), new Vector3f(2f, -3f, 10f),
                new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE));

        SweptSphereMover mover = new SweptSphereMover(mapOf(tris));
        VerticalBodyState grounded = new VerticalBodyState(0f, true, Vector3f.UP, true);

        SweepMoveResult res = mover.move(
                new Vector3f(1.4f, 0f, 0f), new Vector3f(2.4f, 0f, 1.0f), 0.05f, grounded);

        assertThat(res.hitWall()).isTrue();
        assertThat(res.position().x()).isLessThanOrEqualTo(1.52f);
        assertThat(res.position().z()).isGreaterThan(0.3f);
    }

    @Test
    void lowRiserStepsOverWhileTallWallBlocks() {
        List<CollisionTriangle> tris = new java.util.ArrayList<>(flatFloor(0f));
        // 0.3m riser at x=2 (below sphere center 0.5m)
        tris.add(new CollisionTriangle(
                new Vector3f(2f, -0.3f, -5f), new Vector3f(2f, 0f, -5f), new Vector3f(2f, 0f, 5f),
                new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE));
        tris.add(new CollisionTriangle(
                new Vector3f(2f, -0.3f, -5f), new Vector3f(2f, 0f, 5f), new Vector3f(2f, -0.3f, 5f),
                new Vector3f(-1f, 0f, 0f), new TriFlags(0), TerrainType.STONE));

        SweptSphereMover mover = new SweptSphereMover(mapOf(tris));
        VerticalBodyState grounded = new VerticalBodyState(0f, true, Vector3f.UP, true);

        SweepMoveResult res = mover.move(
                new Vector3f(1.2f, 0f, 0f), new Vector3f(2.5f, 0f, 0f), 0.05f, grounded);

        assertThat(res.hitWall()).isFalse();
        assertThat(res.position().x()).isCloseTo(2.5f, offset(0.01f));
    }

    @Test
    void jumpImpulseRisesAndGravityBringsPlayerBackToFloor() {
        SweptSphereMover mover = new SweptSphereMover(mapOf(flatFloor(0f)));
        VerticalBodyState state = new VerticalBodyState(0f, true, Vector3f.UP, true);

        SweepMoveResult jump = mover.move(
                new Vector3f(0f, 0f, 0f), new Vector3f(0.2f, 0f, 0f), 0.05f, state, 10.0f);

        assertThat(jump.position().y()).isLessThan(-0.3f);
        assertThat(jump.bodyState().grounded()).isFalse();

        SweepMoveResult current = jump;
        for (int i = 0; i < 30; i++) {
            current = mover.move(current.position(), current.position(), 0.05f, current.bodyState());
            if (current.bodyState().grounded()) {
                break;
            }
        }
        assertThat(current.bodyState().grounded()).isTrue();
        assertThat(current.position().y()).isCloseTo(0.0f, offset(0.02f));
    }

    @Test
    void voidUndoPreventsSteppingOffFloorWithNoGeometryBelow() {
        List<CollisionTriangle> smallFloor = List.of(
                new CollisionTriangle(
                        new Vector3f(-2f, 0f, -2f), new Vector3f(2f, 0f, -2f), new Vector3f(2f, 0f, 2f),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE),
                new CollisionTriangle(
                        new Vector3f(-2f, 0f, -2f), new Vector3f(2f, 0f, 2f), new Vector3f(-2f, 0f, 2f),
                        Vector3f.UP, new TriFlags(0), TerrainType.STONE)
        );
        SweptSphereMover mover = new SweptSphereMover(mapOf(smallFloor));
        VerticalBodyState grounded = new VerticalBodyState(0f, true, Vector3f.UP, true);

        SweepMoveResult res = mover.move(
                new Vector3f(1.8f, 0f, 0f), new Vector3f(3.0f, 0f, 0f), 0.05f, grounded);

        assertThat(res.voidUndone()).isTrue();
        assertThat(res.position()).isEqualTo(new Vector3f(1.8f, 0f, 0f));
    }

    @Test
    void dynamicDoorBlocksWhenClosedAndAllowsPassageWhenOpen() {
        DynamicCollisionRegistry registry = new DynamicCollisionRegistry();
        registry.registerDoor("_d01", new Vector3f(2f, -1f, 0f), new Vector3f(0.4f, 2f, 4f), 0f, true);

        SweptSphereMover mover = new SweptSphereMover(mapOf(flatFloor(0f)), registry);
        VerticalBodyState grounded = new VerticalBodyState(0f, true, Vector3f.UP, true);

        SweepMoveResult blocked = mover.move(
                new Vector3f(1.2f, 0f, 0f), new Vector3f(2.5f, 0f, 0f), 0.05f, grounded);
        assertThat(blocked.hitWall()).isTrue();
        assertThat(blocked.position().x()).isLessThan(1.5f);

        registry.setDoorOpen("_d01", true);
        SweepMoveResult opened = mover.move(
                new Vector3f(1.2f, 0f, 0f), new Vector3f(2.5f, 0f, 0f), 0.05f, grounded);
        assertThat(opened.hitWall()).isFalse();
        assertThat(opened.position().x()).isCloseTo(2.5f, offset(0.01f));
    }
}

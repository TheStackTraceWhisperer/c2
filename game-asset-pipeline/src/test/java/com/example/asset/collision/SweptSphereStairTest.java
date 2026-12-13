package com.example.asset.collision;

import com.example.asset.config.FfxiPathConfig;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Matrix4f;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.example.asset.parser.ZoneDefParser;
import com.example.asset.reader.DatByteReader;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class SweptSphereStairTest {

    private static final float RUN_SPEED = 5.0f;

    private record WalkMetrics(
            Vector3f endPos,
            float climb,
            float horizDist,
            int wallHits,
            int rollbacks,
            int ungroundedFrames
    ) {
    }

    private static CollisionMap mapOf(List<CollisionTriangle> tris) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : tris) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(0, tris, bbox.build());
        CollisionTransform xf = new CollisionTransform(0, new Matrix4f(), new Matrix4f(), 0, 0, null, 0, "");
        CollisionObject obj = new CollisionObject(0, mesh, xf);
        CollisionObjectGroup group = new CollisionObjectGroup(0, List.of(obj));
        return new CollisionMap(1, 1, 100, 100, 1, 1, new CollisionObjectGroup[][]{{group}});
    }

    private static void addQuad(
            List<CollisionTriangle> out, Vector3f a, Vector3f b, Vector3f c, Vector3f d, Vector3f normal) {
        Vector3f n = normal.normalize();
        out.add(new CollisionTriangle(a, b, c, n, new TriFlags(0), TerrainType.STONE));
        out.add(new CollisionTriangle(a, c, d, n, new TriFlags(0), TerrainType.STONE));
    }

    private static List<CollisionTriangle> staircase(int steps, float stepHeight, float treadDepth) {
        List<CollisionTriangle> tris = new ArrayList<>();
        addQuad(tris, new Vector3f(-5f, 0f, -5f), new Vector3f(5f, 0f, -5f),
                new Vector3f(5f, 0f, 0f), new Vector3f(-5f, 0f, 0f), Vector3f.UP);
        for (int i = 0; i < steps; i++) {
            float yLow = -i * stepHeight;
            float yHigh = -(i + 1) * stepHeight;
            float zStart = i * treadDepth;
            float zEnd = (i == steps - 1) ? zStart + 5.0f : zStart + treadDepth;
            addQuad(tris, new Vector3f(-5f, yLow, zStart), new Vector3f(5f, yLow, zStart),
                    new Vector3f(5f, yHigh, zStart), new Vector3f(-5f, yHigh, zStart), new Vector3f(0f, 0f, -1f));
            addQuad(tris, new Vector3f(-5f, yHigh, zStart), new Vector3f(5f, yHigh, zStart),
                    new Vector3f(5f, yHigh, zEnd), new Vector3f(-5f, yHigh, zEnd), Vector3f.UP);
        }
        return tris;
    }

    private static WalkMetrics walk(CollisionMap map, Vector3f start, Vector3f dir, float seconds, float fps) {
        SweptSphereMover mover = new SweptSphereMover(map);
        float dt = 1.0f / fps;
        int frames = Math.round(seconds * fps);
        VerticalBodyState state = new VerticalBodyState(0f, true, Vector3f.UP, false);
        SweepMoveResult init = mover.move(start, start, dt, state);
        Vector3f pos = init.position();
        state = init.bodyState();

        int wallHits = 0;
        int rollbacks = 0;
        int ungroundedFrames = 0;
        for (int i = 0; i < frames; i++) {
            Vector3f target = pos.add(dir.mul(RUN_SPEED * dt));
            SweepMoveResult step = mover.move(pos, target, dt, state);
            if (step.hitWall()) {
                wallHits++;
            }
            if (step.rolledBack()) {
                rollbacks++;
            }
            if (!step.bodyState().grounded()) {
                ungroundedFrames++;
            }
            pos = step.position();
            state = step.bodyState();
        }
        float horiz = (float) Math.hypot(pos.x() - start.x(), pos.z() - start.z());
        return new WalkMetrics(pos, start.y() - pos.y(), horiz, wallHits, rollbacks, ungroundedFrames);
    }

    @Test
    void walksUpSmallAndMediumStairsAcrossHighAndLowFramerates() {
        for (float stepHeight : new float[]{0.15f, 0.25f}) {
            CollisionMap map = mapOf(staircase(3, stepHeight, 1.0f));
            float expectedClimb = 3.0f * stepHeight;
            for (float fps : new float[]{30f, 60f, 144f, 300f}) {
                WalkMetrics m = walk(map, new Vector3f(0f, 0f, -0.8f), new Vector3f(0f, 0f, 1f), 0.8f, fps);
                assertThat(m.climb()).isCloseTo(expectedClimb, offset(0.01f));
                assertThat(m.wallHits()).isZero();
                assertThat(m.rollbacks()).isZero();
                assertThat(m.ungroundedFrames()).isZero();
            }
        }
    }

    @Test
    void walksUpAndDownWalkableRampsStayingGroundedAndBlocksSteepSlope() {
        float walkableSlope = (float) Math.tan(Math.toRadians(35.0));
        List<CollisionTriangle> walkableTris = new ArrayList<>();
        addQuad(walkableTris, new Vector3f(-5f, 0f, -5f), new Vector3f(5f, 0f, -5f),
                new Vector3f(5f, 0f, 0f), new Vector3f(-5f, 0f, 0f), Vector3f.UP);
        Vector3f upSlopeNormal = new Vector3f(0f, -1f, -walkableSlope).normalize();
        addQuad(walkableTris, new Vector3f(-5f, 0f, 0f), new Vector3f(5f, 0f, 0f),
                new Vector3f(5f, -walkableSlope * 5f, 5f), new Vector3f(-5f, -walkableSlope * 5f, 5f),
                upSlopeNormal);
        CollisionMap walkableMap = mapOf(walkableTris);

        for (float fps : new float[]{30f, 60f, 144f}) {
            WalkMetrics up = walk(walkableMap, new Vector3f(0f, 0f, -1.0f), new Vector3f(0f, 0f, 1f), 0.8f, fps);
            assertThat(up.climb()).isGreaterThan(1.5f);
            assertThat(up.wallHits()).isZero();
            assertThat(up.rollbacks()).isZero();
            assertThat(up.ungroundedFrames()).isZero();

            WalkMetrics down = walk(walkableMap,
                    new Vector3f(0f, -walkableSlope * 4.0f, 4.0f), new Vector3f(0f, 0f, -1f), 0.8f, fps);
            assertThat(down.climb()).isLessThan(-1.5f);
            assertThat(down.wallHits()).isZero();
            assertThat(down.rollbacks()).isZero();
            assertThat(down.ungroundedFrames()).isZero();
        }

        float steepSlope = (float) Math.tan(Math.toRadians(50.0));
        List<CollisionTriangle> steepTris = new ArrayList<>();
        addQuad(steepTris, new Vector3f(-5f, 0f, -5f), new Vector3f(5f, 0f, -5f),
                new Vector3f(5f, 0f, 0f), new Vector3f(-5f, 0f, 0f), Vector3f.UP);
        Vector3f steepNormal = new Vector3f(0f, -1f, -steepSlope).normalize();
        addQuad(steepTris, new Vector3f(-5f, 0f, 0f), new Vector3f(5f, 0f, 0f),
                new Vector3f(5f, -steepSlope * 5f, 5f), new Vector3f(-5f, -steepSlope * 5f, 5f), steepNormal);
        WalkMetrics steep = walk(mapOf(steepTris), new Vector3f(0f, 0f, -1.0f), new Vector3f(0f, 0f, 1f), 0.8f, 60f);
        assertThat(steep.wallHits()).isGreaterThan(0);
        assertThat(steep.climb()).isCloseTo(0.0f, offset(0.05f));
    }

    @Test
    void tallLedgeBlocksWhileLowStepClimbs() {
        CollisionMap tallWall = mapOf(staircase(1, 0.85f, 1.0f));
        WalkMetrics blocked = walk(tallWall, new Vector3f(0f, 0f, -1.0f), new Vector3f(0f, 0f, 1f), 0.6f, 144f);
        assertThat(blocked.wallHits()).isGreaterThan(0);
        assertThat(blocked.climb()).isLessThan(0.05f);

        for (float h : new float[]{0.10f, 0.40f}) {
            WalkMetrics climbed = walk(mapOf(staircase(1, h, 1.0f)),
                    new Vector3f(0f, 0f, -1.0f), new Vector3f(0f, 0f, 1f), 0.6f, 144f);
            assertThat(climbed.climb()).isCloseTo(h, offset(0.01f));
            assertThat(climbed.wallHits()).isZero();
        }
    }

    @Test
    void perTriangleBoundsFilteringPreventsCandidateCapFromDroppingStairTriangles() {
        List<CollisionTriangle> tris = new ArrayList<>();
        for (int i = 0; i < 1100; i++) {
            float zOff = 20.0f + (i % 20) * 0.1f;
            int row = i / 20;
            float xOff = -40.0f + row * 0.5f;
            tris.add(new CollisionTriangle(
                    new Vector3f(xOff, -2f, zOff),
                    new Vector3f(xOff + 0.2f, -2f, zOff),
                    new Vector3f(xOff, 0f, zOff),
                    new Vector3f(0f, 0f, -1f), new TriFlags(0), TerrainType.STONE));
        }
        tris.addAll(staircase(2, 0.20f, 1.0f));

        WalkMetrics m = walk(mapOf(tris), new Vector3f(0f, 0f, -0.8f), new Vector3f(0f, 0f, 1f), 0.8f, 144f);
        assertThat(m.climb()).isCloseTo(0.40f, offset(0.01f));
        assertThat(m.wallHits()).isZero();
        assertThat(m.rollbacks()).isZero();
    }

    @Test
    void realZone230StairsClimbAtHighFpsWhenDatPresent() throws Exception {
        Optional<Path> rom = FfxiPathConfig.resolveRomFile("ROM/1/31.DAT");
        Assumptions.assumeTrue(rom.isPresent(), "Skipping real Zone #230 stair test because DAT files are absent");
        CollisionMap zone230 = ZoneDefParser.parseFromDat(new DatByteReader(Files.readAllBytes(rom.get()))).orElseThrow();

        Vector3f stairBase = new Vector3f(-97.439f, -1.250f, 11.439f);
        Vector3f stairDir = new Vector3f(-0.7071f, 0f, 0.7071f);
        WalkMetrics climb = walk(zone230, stairBase, stairDir, 1.0f, 144f);
        assertThat(climb.climb()).isCloseTo(0.750f, offset(0.01f));
        assertThat(climb.endPos().y()).isCloseTo(-2.000f, offset(0.01f));
        assertThat(climb.wallHits()).isZero();
        assertThat(climb.rollbacks()).isZero();
        assertThat(climb.ungroundedFrames()).isZero();
    }
}

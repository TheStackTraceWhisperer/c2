package com.example.client.desktop.input;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Matrix4f;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.example.client.desktop.scene.SceneCamera;
import com.example.common.protocol.MovementFlags;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MovementInputHandlerPhysicsTest {

    @Test
    @DisplayName("Client movement prediction snaps upward along sloped floor within MAX_STEP_HEIGHT")
    void testClientCollisionFloorClamping() {
        // Elevated ramp platform at y = -0.6m (-Y = Up in native FFXI, normal pointing -Y)
        List<CollisionTriangle> rampTris = List.of(
                tri(-20f, -0.6f, -20f, 20f, -0.6f, -20f, 20f, -0.6f, 20f, 0f, -1f, 0f, 0),
                tri(-20f, -0.6f, -20f, 20f, -0.6f, 20f, -20f, -0.6f, 20f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem collisionSystem = singleObjectCollision(rampTris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.setPosition(0.0f, 0.0f, 0.0f);
        SceneCamera camera = new SceneCamera();

        var res = handler.compute(
                true, false, false, false, false, camera,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.1f, 100L, collisionSystem
        );

        assertEquals(-0.6f, res.y(), 0.001f, "Client prediction must follow floor height up within MAX_STEP_HEIGHT");
        assertEquals(-0.6f, res.simY(), 0.001f);
        assertTrue(res.vy() < 0.0f, "Climbing upward in -Y=Up space must emit negative vy");
    }

    @Test
    @DisplayName("Client movement prediction stops before a vertical collision wall")
    void testClientCollisionWallStop() {
        List<CollisionTriangle> wallTris = List.of(
                tri(-10f, -5f, 0.5f, 10f, -5f, 0.5f, 10f, 2f, 0.5f, 0f, 0f, -1f, 0),
                tri(-10f, -5f, 0.5f, 10f, 2f, 0.5f, -10f, 2f, 0.5f, 0f, 0f, -1f, 0)
        );
        ZoneCollisionSystem collisionSystem = singleObjectCollision(wallTris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.setPosition(0.0f, 0.0f, 0.0f);
        SceneCamera camera = new SceneCamera();

        // Moving 0.6m North toward a wall at z = 0.5f must stop at wall - pullback margin (0.4f)
        var res = handler.compute(
                true, false, false, false, false, camera,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.1f, 100L, collisionSystem
        );

        assertTrue(res.z() <= 0.5f, "Client predicted position must not penetrate wall at z=0.5");
    }

    @Test
    @DisplayName("Client movement prediction honors TriFlags.isHitWall() barriers")
    void testClientCollisionBarrierFlagStop() {
        // Geometrically valid 53-degree ramp/barrier passing through (y=-0.8, z=0.5) with normal (0, -0.6, -0.8);
        // |ny| >= WALL_NORMAL_Y_MAX so only TriFlags(0x40) marks it as an impassable wall barrier.
        List<CollisionTriangle> barrierTris = List.of(
                tri(-10f, -4.8f, 3.5f, 10f, 3.2f, -2.5f, 10f, -4.8f, 3.5f, 0f, -0.6f, -0.8f, 0x40),
                tri(-10f, -4.8f, 3.5f, -10f, 3.2f, -2.5f, 10f, 3.2f, -2.5f, 0f, -0.6f, -0.8f, 0x40)
        );
        ZoneCollisionSystem collisionSystem = singleObjectCollision(barrierTris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.setPosition(0.0f, 0.0f, 0.0f);
        SceneCamera camera = new SceneCamera();

        var res = handler.compute(
                true, false, false, false, false, camera,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.1f, 100L, collisionSystem
        );

        assertTrue(res.z() <= 0.5f, "Client predicted position must honor TriFlags.isHitWall()");
    }

    @Test
    @DisplayName("High spawn settles smoothly under gravity even when completely idle, emitting FALLING then landing IDLE")
    void testHighSpawnIdleFallsAndLandsCleanly() {
        ZoneCollisionSystem floorAt0 = flatFloorCollision(0.0f);
        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, -50.0f, 0.0f, 0.0f, 0.0f);

        boolean sawFalling = false;
        int packetsSent = 0;
        MovementInputHandler.MovementResult last = null;
        long nowMs = 0L;

        for (int i = 0; i < 80; i++) {
            nowMs += 50L;
            last = handler.compute(0.0f, 0.0f, false, 0.0f, 0.05f, nowMs, floorAt0);
            if ((last.moveFlags() & MovementFlags.FALLING) != 0) {
                sawFalling = true;
                assertTrue(last.vy() > 0.0f, "Falling velocity must be positive (+Y=Down)");
                assertFalse(handler.isGrounded());
            }
            if (last.shouldSendPacket()) {
                packetsSent++;
            }
            if (handler.isGrounded() && last.simY() == 0.0f && i > 50) {
                break;
            }
        }

        assertNotNull(last);
        assertTrue(sawFalling, "Idle character spawned 50m high must immediately fall under gravity");
        assertTrue(packetsSent >= 20, "Idle fall must dispatch 20 Hz network updates to server");
        assertTrue(handler.isGrounded(), "Character must land grounded on floor");
        assertEquals(0.0f, last.simY(), 0.001f);
        assertEquals(0.0f, last.vy(), 0.001f);
        assertEquals(MovementFlags.IDLE, last.moveFlags());
    }

    @Test
    @DisplayName("35m cliff drop reaches terminal velocity without exceeding it and lands cleanly at floorY")
    void test80mDropReachesTerminalVelocityAndLandsCleanly() {
        // High ledge at y = -35 for z <= 1.0, lower ground at y = 0.0 everywhere
        List<CollisionTriangle> tris = List.of(
                tri(-50f, 0f, -50f, 50f, 0f, -50f, 50f, 0f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, 0f, -50f, 50f, 0f, 50f, -50f, 0f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, -35f, -50f, 50f, -35f, -50f, 50f, -35f, 1f, 0f, -1f, 0f, 0),
                tri(-50f, -35f, -50f, 50f, -35f, 1f, -50f, -35f, 1f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem cliffCollision = singleObjectCollision(tris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, -35.0f, 0.5f, 0.0f, 0.0f);

        // Step 1: Establish grounded on cliff top at y = -35.0
        var onLedge = handler.compute(0.0f, 0.0f, false, 0.0f, 0.05f, 50L, cliffCollision);
        assertTrue(handler.isGrounded());
        assertEquals(-35.0f, onLedge.simY(), 0.001f);

        // Walk forward off the cliff (past z = 1.0) and fall 80m to ground at y = 0.0
        float maxObservedVy = 0.0f;
        boolean sawFalling = false;
        long nowMs = 50L;
        MovementInputHandler.MovementResult res = onLedge;
        for (int i = 0; i < 80; i++) {
            nowMs += 50L;
            float fwd = (i < 4) ? 1.0f : 0.0f; // Walk off edge, then free-fall
            res = handler.compute(fwd, 0.0f, false, 0.0f, 0.05f, nowMs, cliffCollision);
            if ((res.moveFlags() & MovementFlags.FALLING) != 0) {
                sawFalling = true;
            }
            maxObservedVy = Math.max(maxObservedVy, res.vy());
            assertTrue(res.vy() <= MovementInputHandler.TERMINAL_VELOCITY + 0.001f,
                    "Downward speed must never exceed TERMINAL_VELOCITY");
            if (handler.isGrounded() && res.simY() >= -0.001f) {
                break;
            }
        }

        assertTrue(sawFalling, "Stepping off 80m ledge must enter FALLING");
        assertEquals(MovementInputHandler.TERMINAL_VELOCITY, maxObservedVy, 0.01f,
                "80m drop must reach terminal velocity (50 m/s)");
        assertTrue(handler.isGrounded());
        assertEquals(0.0f, res.simY(), 0.001f);
        assertEquals(0.0f, res.vy(), 0.001f);
    }

    @Test
    @DisplayName("Jump applies upward impulse, transitions JUMP -> FALLING -> grounded IDLE, and prevents mid-air double jump")
    void testJumpAndFallTransitionsNoDoubleJump() {
        ZoneCollisionSystem floorAt0 = flatFloorCollision(0.0f);
        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

        // Press jump on ground
        var jumpStart = handler.compute(0.0f, 0.0f, true, 0.0f, 0.05f, 50L, floorAt0);
        assertEquals(MovementFlags.JUMP, jumpStart.moveFlags() & MovementFlags.JUMP);
        assertTrue(jumpStart.simY() < 0.0f, "Jump must lift character upward (-Y=Up)");
        assertTrue(jumpStart.vy() < 0.0f);
        assertFalse(handler.isGrounded());

        // Release jump then try re-pressing mid-air -> must NOT re-impulse (no double jump)
        float minY = jumpStart.simY();
        boolean sawFalling = false;
        long nowMs = 50L;
        MovementInputHandler.MovementResult res = jumpStart;
        for (int i = 0; i < 40; i++) {
            nowMs += 50L;
            boolean midAirRepress = (i == 5); // Attempt double-jump mid-air
            res = handler.compute(0.0f, 0.0f, midAirRepress, 0.0f, 0.05f, nowMs, floorAt0);
            minY = Math.min(minY, res.simY());
            if ((res.moveFlags() & MovementFlags.FALLING) != 0) {
                sawFalling = true;
            }
            if (handler.isGrounded()) {
                break;
            }
        }

        // Peak height for v0=-9.5, g=29.4 is ~1.535m (no double-jump boost!)
        assertTrue(minY < -1.0f && minY > -1.7f, "Expected single-jump peak around -1.4m to -1.55m, got " + minY);
        assertTrue(sawFalling, "Descending phase of jump must emit MovementFlags.FALLING");
        assertTrue(handler.isGrounded(), "Jump must land back on floor");
        assertEquals(0.0f, res.simY(), 0.001f);
        assertEquals(0.0f, res.vy(), 0.001f);
        assertEquals(MovementFlags.IDLE, res.moveFlags());
    }

    @Test
    @DisplayName("Analog input overload scales speed proportionally below 1.0 and clamps combined vector magnitude to <= 1.0")
    void testAnalogInputClampingAndProportionalSpeed() {
        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

        // Half stick forward (0.5, 0.0) -> 50% of MOVE_SPEED = 3.0 m/s North (+Z)
        var walk = handler.compute(0.5f, 0.0f, false, 0.0f, 0.1f, 100L, null);
        assertEquals(0.0f, walk.vx(), 0.001f);
        assertEquals(MovementInputHandler.MOVE_SPEED * 0.5f, walk.vz(), 0.001f);
        assertEquals(0.3f, walk.z(), 0.001f);

        // Oversaturated combined keyboard + stick (1.5, 1.5) -> clamped to unit diagonal magnitude 1.0
        var clamped = handler.compute(1.5f, 1.5f, false, 0.0f, 0.1f, 200L, null);
        double speed = Math.hypot(clamped.vx(), clamped.vz());
        assertEquals(MovementInputHandler.MOVE_SPEED, speed, 0.001f);
        assertEquals(45.0f, clamped.yaw(), 0.01f);
    }

    @Test
    @DisplayName("resetForZoneTransition clears vy, wasMoving, lastPacketTimeMs, grounded and applies arrival pose")
    void testResetForZoneTransitionClearsState() {
        ZoneCollisionSystem floorAt0 = flatFloorCollision(0.0f);
        MovementInputHandler handler = new MovementInputHandler();
        handler.setPosition(0.0f, -20.0f, 0.0f);

        // Fall & move to dirty internal velocity/packet state
        var falling = handler.compute(1.0f, 0.0f, false, 0.0f, 0.1f, 500L, floorAt0);
        assertTrue(falling.vy() > 0.0f);
        assertTrue(handler.isWasMoving());
        assertEquals(500L, handler.getLastPacketTimeMs());

        handler.resetForZoneTransition(10.0f, -2.0f, 20.0f, 90.0f, 5.0f);
        assertEquals(10.0f, handler.getSimX(), 0.001f);
        assertEquals(-2.0f, handler.getSimY(), 0.001f);
        assertEquals(20.0f, handler.getSimZ(), 0.001f);
        assertEquals(0.0f, handler.getSimVy(), 0.001f);
        assertEquals(90.0f, handler.getSimYaw(), 0.001f);
        assertEquals(5.0f, handler.getSimPitch(), 0.001f);
        assertFalse(handler.isGrounded());
        assertFalse(handler.isWasMoving());
        assertEquals(-1000L, handler.getLastPacketTimeMs());
    }

    @Test
    @DisplayName("Walking and jumping under a 1.8m overpass stays below the bridge deck")
    void testWalkingAndJumpingUnderOverpassNeverTeleportsOntoBridge() {
        List<CollisionTriangle> tris = List.of(
                // Ground at y = 0.0
                tri(-50f, 0f, -50f, 50f, 0f, -50f, 50f, 0f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, 0f, -50f, 50f, 0f, 50f, -50f, 0f, 50f, 0f, -1f, 0f, 0),
                // Bridge deck 2.5m above ground (above 1.535m jump apex + 0.5m sphere probe)
                tri(-50f, -2.5f, -50f, 50f, -2.5f, -50f, 50f, -2.5f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, -2.5f, -50f, 50f, -2.5f, 50f, -50f, -2.5f, 50f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem bridgeCollision = singleObjectCollision(tris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

        // Walking forward under bridge remains at y = 0.0
        var walk = handler.compute(1.0f, 0.0f, false, 0.0f, 0.1f, 100L, bridgeCollision);
        assertEquals(0.0f, walk.simY(), 0.001f);
        assertTrue(handler.isGrounded());

        // Jumping under bridge reaches ~-1.535m apex (strictly below -2.5m bridge) and lands back at 0.0
        var jump = handler.compute(0.0f, 0.0f, true, 0.0f, 0.05f, 150L, bridgeCollision);
        assertTrue(jump.simY() < 0.0f && jump.simY() > -2.5f);
        MovementInputHandler.MovementResult cur = jump;
        for (int i = 0; i < 30 && !handler.isGrounded(); i++) {
            cur = handler.compute(0.0f, 0.0f, false, 0.0f, 0.05f, 200L + i * 50L, bridgeCollision);
            assertTrue(cur.simY() > -2.4f, "Must never snap onto overhead bridge at -2.5m");
        }
        assertTrue(handler.isGrounded());
        assertEquals(0.0f, cur.simY(), 0.001f);
    }

    @Test
    @DisplayName("Jumping under a -2.0m bridge at 40 Hz (exact simVy==0 apex) never snaps onto bridge deck")
    void testJumpApexAtExactZeroVyUnderBridgeNeverTeleportsOntoBridge() {
        List<CollisionTriangle> tris = List.of(
                // Ground at y = 0.0
                tri(-50f, 0f, -50f, 50f, 0f, -50f, 50f, 0f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, 0f, -50f, 50f, 0f, 50f, -50f, 0f, 50f, 0f, -1f, 0f, 0),
                // Overhead bridge deck at y = -2.5m
                tri(-50f, -2.5f, -50f, 50f, -2.5f, -50f, 50f, -2.5f, 50f, 0f, -1f, 0f, 0),
                tri(-50f, -2.5f, -50f, 50f, -2.5f, 50f, -50f, -2.5f, 50f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem bridgeCollision = singleObjectCollision(tris);

        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

        // dt = 0.025f (40 Hz): GRAVITY * dt = 0.5f, JUMP_IMPULSE = -7.5f -> hits exact simVy == 0.0f at frame 15
        boolean sawZeroVyApex = false;
        MovementInputHandler.MovementResult cur = handler.compute(0.0f, 0.0f, true, 0.0f, 0.025f, 25L, bridgeCollision);
        assertFalse(handler.isGrounded());

        for (int i = 1; i <= 50; i++) {
            cur = handler.compute(0.0f, 0.0f, false, 0.0f, 0.025f, 25L * (i + 1), bridgeCollision);
            if (!handler.isGrounded() && Math.abs(handler.getSimVy()) < 1.0f) {
                sawZeroVyApex = true;
            }
            assertTrue(cur.simY() > -2.4f, "Must never snap onto -2.5m overhead bridge at apex");
            if (handler.isGrounded()) {
                break;
            }
        }

        assertTrue(sawZeroVyApex, "40 Hz jump must pass through apex");
        assertTrue(handler.isGrounded());
        assertEquals(0.0f, cur.simY(), 0.001f);
    }

    @Test
    @DisplayName("Idle character with no floor beneath XZ (NaN floor) does not spam 20 Hz IDLE packets")
    void testIdleWithoutFloorBeneathDoesNotSpamPackets() {
        // Wall-only collision system (no floor beneath (0, 0), so findFloorY returns NaN)
        List<CollisionTriangle> wallOnly = List.of(
                tri(-10f, -5f, 5f, 10f, -5f, 5f, 10f, 2f, 5f, 0f, 0f, -1f, 0)
        );
        ZoneCollisionSystem noFloorCollision = singleObjectCollision(wallOnly);

        MovementInputHandler handler = new MovementInputHandler();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

        for (int i = 0; i < 10; i++) {
            var res = handler.compute(0.0f, 0.0f, false, 0.0f, 0.05f, 50L * (i + 1), noFloorCollision);
            assertFalse(res.shouldSendPacket(), "Idle character over NaN floor must not spam network packets");
            assertEquals(0.0f, res.simY(), 0.001f);
            assertEquals(MovementFlags.IDLE, res.moveFlags());
        }
    }

    private static ZoneCollisionSystem flatFloorCollision(float floorY) {
        return singleObjectCollision(List.of(
                tri(-50f, floorY, -50f, 50f, floorY, -50f, 50f, floorY, 50f, 0f, -1f, 0f, 0),
                tri(-50f, floorY, -50f, 50f, floorY, 50f, -50f, floorY, 50f, 0f, -1f, 0f, 0)
        ));
    }

    private static CollisionTriangle tri(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float nx, float ny, float nz,
            int flags
    ) {
        return new CollisionTriangle(
                new Vector3f(x0, y0, z0),
                new Vector3f(x1, y1, z1),
                new Vector3f(x2, y2, z2),
                new Vector3f(nx, ny, nz),
                new TriFlags(flags),
                TerrainType.STONE
        );
    }

    private static ZoneCollisionSystem singleObjectCollision(List<CollisionTriangle> tris) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : tris) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(1, tris, bbox.build());
        Matrix4f identity = new Matrix4f();
        CollisionTransform transform = new CollisionTransform(1, identity, identity, 0, 0, null, 0, "");
        CollisionObject obj = new CollisionObject(1, mesh, transform);
        CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
        return new ZoneCollisionSystem(new CollisionMap(1, 1, 64, 64, 1, 1, new CollisionObjectGroup[][]{{group}}));
    }
}

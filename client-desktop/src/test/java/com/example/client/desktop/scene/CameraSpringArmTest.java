package com.example.client.desktop.scene;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.collision.DynamicCollisionRegistry;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Matrix4f;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraSpringArmTest {

    private static Vector3f v(float x, float y, float z) {
        return new Vector3f(x, y, z);
    }

    private static CollisionTriangle tri(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float nx, float ny, float nz,
            int flags
    ) {
        return new CollisionTriangle(v(x0, y0, z0), v(x1, y1, z1), v(x2, y2, z2), v(nx, ny, nz), new TriFlags(flags), TerrainType.STONE);
    }

    private static ZoneCollisionSystem collisionWithObjects(List<CollisionObject> objects) {
        CollisionObjectGroup group = new CollisionObjectGroup(1, objects);
        return new ZoneCollisionSystem(new CollisionMap(1, 1, 128, 128, 1, 1, new CollisionObjectGroup[][]{{group}}));
    }

    private static CollisionObject objectOf(List<CollisionTriangle> triangles, int miscFlags) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle t : triangles) {
            bbox.include(t.v0()).include(t.v1()).include(t.v2());
        }
        CollisionMesh mesh = new CollisionMesh(1, triangles, bbox.build());
        Matrix4f identity = new Matrix4f();
        CollisionTransform xf = new CollisionTransform(1, identity, identity, 0, miscFlags, null, 0, "");
        return new CollisionObject(1, mesh, xf);
    }

    private static ZoneCollisionSystem singleWall(float zPlane, int flags, int miscFlags) {
        List<CollisionTriangle> wall = List.of(
                tri(-10f, -10f, zPlane, 10f, -10f, zPlane, 10f, 5f, zPlane, 0f, 0f, 1f, flags),
                tri(-10f, -10f, zPlane, 10f, 5f, zPlane, -10f, 5f, zPlane, 0f, 0f, 1f, flags)
        );
        return collisionWithObjects(List.of(objectOf(wall, miscFlags)));
    }

    @Test
    @DisplayName("Damped focus tracks at ~25% per 60Hz tick and snaps on teleports > 10m")
    void testFocusDampingAndTeleportSnap() {
        CameraSpringArm arm = new CameraSpringArm();
        CameraRigState state = new CameraRigState();
        float dt = 1.0f / 60.0f;

        arm.step(state, 0f, 0f, 0f, 0f, 0f, 0f, 6.0f, dt, false, null);
        assertEquals(0.0f, state.getFocusX(), 1e-4f);

        arm.step(state, 4.0f, 0f, 0f, 0f, 0f, 0f, 6.0f, dt, false, null);
        assertEquals(1.0f, state.getFocusX(), 0.02f);

        arm.step(state, 50.0f, 0f, 0f, 0f, 0f, 0f, 6.0f, dt, false, null);
        assertEquals(50.0f, state.getFocusX(), 1e-4f);
    }

    @Test
    @DisplayName("Fast pull-in on wall hit followed by slow damped spring-out when clear")
    void testFastPullInAndSlowSpringOut() {
        CameraSpringArm arm = new CameraSpringArm();
        CameraRigState state = new CameraRigState();
        ZoneCollisionSystem wall = singleWall(-2.5f, 0x40, 0);
        float dt = 1.0f / 60.0f;

        arm.step(state, 0f, 0f, 0f, 0f, 0f, 0f, 8.0f, dt, true, wall);
        float pulledIn = state.getActualDistance();
        assertTrue(pulledIn < 2.5f, "Eye must pull in immediately in front of wall at z=-2.5, got " + pulledIn);

        var open = arm.step(state, 0f, 0f, 0f, 0f, 0f, 0f, 8.0f, dt, false, null);
        float afterOneOpenTick = state.getActualDistance();
        assertTrue(afterOneOpenTick > pulledIn && afterOneOpenTick < 4.5f,
                "Spring-out must ease gradually instead of snapping back to 8.0: " + afterOneOpenTick);
        assertTrue(Math.hypot(open.eyeX(), open.eyeZ()) < 4.5f);
    }

    @Test
    @DisplayName("Camera ray skips cam_pass triangles (miscFlags != 0 with HIT_WALL) and open doors")
    void testCamPassAndOpenDoorSkip() {
        CameraSpringArm arm = new CameraSpringArm();
        CameraRigState state = new CameraRigState();
        ZoneCollisionSystem camPassWall = singleWall(-2.0f, 0x40, 0x01);

        var out = arm.step(state, 0f, 0f, 0f, 0f, 0f, 0f, 6.0f, 1.0f / 60.0f, true, camPassWall);
        assertEquals(-6.0f, out.eyeZ(), 0.02f, "cam_pass wall must not occlude camera");

        CollisionMap emptyMap = new CollisionMap(1, 1, 64, 64, 1, 1, new CollisionObjectGroup[][]{{new CollisionObjectGroup(1, List.of())}});
        DynamicCollisionRegistry registry = new DynamicCollisionRegistry();
        registry.registerDoor("door1", v(0f, -1f, -2f), v(4f, 4f, 0.5f), 0.0f, true);
        ZoneCollisionSystem doorSys = new ZoneCollisionSystem(emptyMap, registry);

        CameraRigState closedState = new CameraRigState();
        var closedOut = arm.step(closedState, 0f, 0f, 0f, 0f, 0f, 0f, 6.0f, 1.0f / 60.0f, true, doorSys);
        assertTrue(closedOut.eyeZ() > -2.0f, "Closed door must pull camera in: " + closedOut.eyeZ());

        registry.setDoorOpen("door1", true);
        CameraRigState openState = new CameraRigState();
        var openOut = arm.step(openState, 0f, 0f, 0f, 0f, 0f, 0f, 6.0f, 1.0f / 60.0f, true, doorSys);
        assertEquals(-6.0f, openOut.eyeZ(), 0.02f, "Open door must let camera pass");
    }

    @Test
    @DisplayName("Floor and ceiling clearance keep eye >= 0.2m clear in -Y=Up coordinates")
    void testFloorAndCeilingClearance() {
        CameraSpringArm arm = new CameraSpringArm();
        List<CollisionTriangle> floor = List.of(
                tri(-20f, 0f, -20f, 20f, 0f, -20f, 20f, 0f, 20f, 0f, -1f, 0f, 0),
                tri(-20f, 0f, -20f, 20f, 0f, 20f, -20f, 0f, 20f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem floorSys = collisionWithObjects(List.of(objectOf(floor, 0)));
        CameraRigState floorState = new CameraRigState();
        var floorOut = arm.step(floorState, 0f, 0f, 0f, 0f, 0f, -40f, 6.0f, 1.0f / 60.0f, true, floorSys);
        assertTrue(floorOut.eyeY() <= -0.20f + 1e-3f, "Eye must stay above floor by >= 0.2m: " + floorOut.eyeY());

        List<CollisionTriangle> ceiling = List.of(
                tri(-20f, -3f, -20f, 20f, -3f, -20f, 20f, -3f, 20f, 0f, 1f, 0f, 0),
                tri(-20f, -3f, -20f, 20f, -3f, 20f, -20f, -3f, 20f, 0f, 1f, 0f, 0)
        );
        ZoneCollisionSystem ceilSys = collisionWithObjects(List.of(objectOf(ceiling, 0)));
        CameraRigState ceilState = new CameraRigState();
        var ceilOut = arm.step(ceilState, 0f, 0f, 0f, 0f, 0f, 45f, 6.0f, 1.0f / 60.0f, true, ceilSys);
        assertTrue(ceilOut.eyeY() >= -3.0f + 0.20f - 1e-3f, "Eye must stay below ceiling by >= 0.2m: " + ceilOut.eyeY());
    }

    @Test
    @DisplayName("Side-bar +-0.17m horizontal probes nudge eye sideways around a thin pole")
    void testSideBarPoleNudge() {
        List<CollisionTriangle> poleFaces = List.of(
                tri(-0.04f, -3f, -6.1f, -0.04f, 1f, -6.1f, -0.04f, 1f, -5.9f, -1f, 0f, 0f, 0),
                tri(-0.04f, -3f, -6.1f, -0.04f, 1f, -5.9f, -0.04f, -3f, -5.9f, -1f, 0f, 0f, 0),
                tri(0.04f, -3f, -5.9f, 0.04f, 1f, -5.9f, 0.04f, 1f, -6.1f, 1f, 0f, 0f, 0),
                tri(0.04f, -3f, -5.9f, 0.04f, 1f, -6.1f, 0.04f, -3f, -6.1f, 1f, 0f, 0f, 0)
        );
        ZoneCollisionSystem poleSys = collisionWithObjects(List.of(objectOf(poleFaces, 0)));
        org.joml.Vector3f focus = new org.joml.Vector3f(0f, -1f, 0f);
        org.joml.Vector3f eye = new org.joml.Vector3f(0f, -1f, -6f);

        CameraOcclusionResolver.applySideBarNudge(poleSys, focus, eye);
        assertTrue(Math.abs(eye.x) >= 0.20f, "Side-bar probes must nudge eye clear of pole: eyeX=" + eye.x);
    }

    @Test
    @DisplayName("Rear-wall guard stops distance spring short of a wall behind player without bouncing")
    void testRearWallGuardPreventsBounce() {
        CameraSpringArm arm = new CameraSpringArm();
        CameraRigState state = new CameraRigState();
        ZoneCollisionSystem rearWall = singleWall(-2.0f, 0x40, 0);
        state.snapFocus(0f, -1f, 0f);
        state.setActualDistance(1.2f);
        org.joml.Vector3f backward = new org.joml.Vector3f(0f, 0f, -1f);

        for (int i = 0; i < 30; i++) {
            arm.stepDistanceSpring(state, 6.0f, backward, 1.0f, rearWall);
        }
        assertTrue(state.getActualDistance() <= 1.55f,
                "Rear-wall guard must hold spring distance <= 1.5m (WALL_GAP=0.5 before z=-2): " + state.getActualDistance());
    }

    @Test
    @DisplayName("Auto-chase cam waits 4 ticks and 0.5m player travel before drifting behind facing")
    void testAutoChaseDelayAndDrift() {
        CameraSpringArm arm = new CameraSpringArm();
        CameraRigState state = new CameraRigState();
        state.setAutoChaseEnabled(true);
        state.notifyManualInput(0f, 0f);
        float dt = 1.0f / 60.0f;

        float camYaw = 45.0f;
        for (int i = 0; i < 10; i++) {
            var out = arm.step(state, 0f, 0f, 0.2f, 0f, camYaw, 15f, 6f, dt, false, null);
            camYaw = out.yaw();
        }
        assertEquals(45.0f, camYaw, 1e-4f, "Chase cam must stay idle until player travels > 0.5m");

        for (int i = 0; i < 3; i++) {
            var out = arm.step(state, 0f, 0f, 1.0f, 0f, camYaw, 15f, 6f, dt, false, null);
            camYaw = out.yaw();
        }
        assertEquals(45.0f, camYaw, 1e-4f, "Chase cam must wait 4 ticks after moving > 0.5m");

        for (int i = 0; i < 10; i++) {
            var out = arm.step(state, 0f, 0f, 1.0f + i * 0.2f, 0f, camYaw, 15f, 6f, dt, false, null);
            camYaw = out.yaw();
        }
        assertTrue(camYaw < 45.0f && camYaw >= 0.0f, "Chase cam must drift toward player facing (0 deg): " + camYaw);
    }
}

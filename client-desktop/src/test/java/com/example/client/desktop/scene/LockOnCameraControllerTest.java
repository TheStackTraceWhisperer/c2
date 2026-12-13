package com.example.client.desktop.scene;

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
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LockOnCameraControllerTest {

    @Test
    @DisplayName("Lock-on eases look toward midpoint between player and target and frames within cone")
    void testMidpointEaseAndConeFraming() {
        LockOnCameraController controller = new LockOnCameraController();
        CameraRigState state = new CameraRigState();
        state.setLockTarget(0.0f, 0.0f, 10.0f, true);
        state.snapFocus(0.0f, -1.0f, 0.0f);

        float eyeX = 6.0f;
        float eyeY = -3.0f;
        float eyeZ = -4.0f;
        float dt = 1.0f / 60.0f;

        LockOnCameraController.Output out = null;
        for (int i = 0; i < 20; i++) {
            out = controller.step(state, 0.0f, 0.0f, 0.0f, eyeX, eyeY, eyeZ, 50.0f, dt, false, null);
            eyeX = out.eyeX();
            eyeY = out.eyeY();
            eyeZ = out.eyeZ();
        }

        assertEquals(0.0f, out.lookX(), 0.05f);
        assertEquals(-1.0f, out.lookY(), 0.05f);
        assertEquals(5.0f, out.lookZ(), 0.1f, "Look point must converge toward player-target midpoint (z=5)");
        assertTrue(out.eyeZ() < 0.0f, "Camera eye must be clamped into behind-player cone (z < 0), got " + out.eyeZ());
        assertTrue(Math.abs(out.eyeX()) < 3.5f, "Lateral offset must be rotated inside cone: eyeX=" + out.eyeX());
    }

    @Test
    @DisplayName("Lock-on runs shared occlusion tail when wall blocks line from player to camera")
    void testLockOnOcclusionTail() {
        List<CollisionTriangle> wall = List.of(
                new CollisionTriangle(
                        new Vector3f(-10f, -10f, -2.0f), new Vector3f(10f, -10f, -2.0f), new Vector3f(10f, 5f, -2.0f),
                        new Vector3f(0f, 0f, 1f), new TriFlags(0x40), TerrainType.STONE
                ),
                new CollisionTriangle(
                        new Vector3f(-10f, -10f, -2.0f), new Vector3f(10f, 5f, -2.0f), new Vector3f(-10f, 5f, -2.0f),
                        new Vector3f(0f, 0f, 1f), new TriFlags(0x40), TerrainType.STONE
                )
        );
        BoundingBox bbox = BoundingBox.builder()
                .include(new Vector3f(-10f, -10f, -2f)).include(new Vector3f(10f, 5f, -2f)).build();
        CollisionMesh mesh = new CollisionMesh(1, wall, bbox);
        Matrix4f id = new Matrix4f();
        CollisionObject obj = new CollisionObject(1, mesh, new CollisionTransform(1, id, id, 0, 0, null, 0, ""));
        ZoneCollisionSystem sys = new ZoneCollisionSystem(
                new CollisionMap(1, 1, 64, 64, 1, 1, new CollisionObjectGroup[][]{{new CollisionObjectGroup(1, List.of(obj))}})
        );

        LockOnCameraController controller = new LockOnCameraController();
        CameraRigState state = new CameraRigState();
        state.setLockTarget(0.0f, 0.0f, 8.0f, true);

        var out = controller.step(state, 0.0f, 0.0f, 0.0f, 0.0f, -2.0f, -7.0f, 50.0f, 1.0f / 60.0f, true, sys);
        assertTrue(out.eyeZ() > -2.0f, "Wall at z=-2 must pull lock-on eye forward: eyeZ=" + out.eyeZ());
    }
}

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
import com.example.client.desktop.input.GamepadSnapshot;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneCameraTest {

    private static com.example.asset.geometry.Vector3f v(float x, float y, float z) {
        return new com.example.asset.geometry.Vector3f(x, y, z);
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

    private static ZoneCollisionSystem singleObjectCollision(List<CollisionTriangle> triangles) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : triangles) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        CollisionMesh mesh = new CollisionMesh(1, triangles, bbox.build());
        Matrix4f identity = new Matrix4f();
        CollisionTransform transform = new CollisionTransform(1, identity, identity, 0, 0, null, 0, "");
        CollisionObject obj = new CollisionObject(1, mesh, transform);
        CollisionObjectGroup group = new CollisionObjectGroup(1, List.of(obj));
        return new ZoneCollisionSystem(new CollisionMap(1, 1, 64, 64, 1, 1, new CollisionObjectGroup[][]{{group}}));
    }

    @Test
    @DisplayName("Default camera initializes to North (0 deg yaw), 25 deg pitch, 8m distance")
    void testDefaultInitialization() {
        SceneCamera camera = new SceneCamera();

        assertEquals(0.0f, camera.getYaw(), 0.001f);
        assertEquals(25.0f, camera.getPitch(), 0.001f);
        assertEquals(8.0f, camera.getDistance(), 0.001f);

        assertEquals(0.0f, camera.getForwardX(), 0.001f);
        assertEquals(1.0f, camera.getForwardZ(), 0.001f);
        assertEquals(1.0f, camera.getRightX(), 0.001f);
        assertEquals(0.0f, camera.getRightZ(), 0.001f);
    }

    @Test
    @DisplayName("Rotating yaw 90 degrees faces East (+X) and updates forward/right vectors")
    void testYawRotationEast() {
        SceneCamera camera = new SceneCamera();
        camera.setYaw(90.0f);

        assertEquals(90.0f, camera.getYaw(), 0.001f);
        assertEquals(1.0f, camera.getForwardX(), 0.001f);
        assertEquals(0.0f, camera.getForwardZ(), 0.001f);
        assertEquals(0.0f, camera.getRightX(), 0.001f);
        assertEquals(-1.0f, camera.getRightZ(), 0.001f);
    }

    @Test
    @DisplayName("Yaw normalizes within [0, 360) degrees on negative or overflow values")
    void testYawNormalization() {
        SceneCamera camera = new SceneCamera();

        camera.setYaw(-90.0f);
        assertEquals(270.0f, camera.getYaw(), 0.001f);

        camera.setYaw(450.0f);
        assertEquals(90.0f, camera.getYaw(), 0.001f);
    }

    @Test
    @DisplayName("Pitch clamps strictly between MIN_PITCH and MAX_PITCH degrees")
    void testPitchClamping() {
        SceneCamera camera = new SceneCamera();

        camera.setPitch(95.0f);
        assertEquals(SceneCamera.MAX_PITCH, camera.getPitch(), 0.001f);

        camera.setPitch(-95.0f);
        assertEquals(SceneCamera.MIN_PITCH, camera.getPitch(), 0.001f);
    }

    @Test
    @DisplayName("Distance clamps between MIN_DISTANCE and MAX_DISTANCE bounds")
    void testDistanceClamping() {
        SceneCamera camera = new SceneCamera();

        camera.zoom(-20.0f);
        assertEquals(SceneCamera.MIN_DISTANCE, camera.getDistance(), 0.001f);

        camera.zoom(150.0f);
        assertEquals(SceneCamera.MAX_DISTANCE, camera.getDistance(), 0.001f);
    }

    @Test
    @DisplayName("Camera eye is positioned behind target based on yaw and pitch")
    void testEyePositioning() {
        SceneCamera camera = new SceneCamera();
        camera.setTarget(10.0f, 0.0f, 20.0f);
        camera.setPitch(0.0f);
        camera.setDistance(10.0f);
        camera.setYaw(0.0f);

        assertEquals(10.0f, camera.getEyeX(), 0.001f);
        assertEquals(-1.0f, camera.getEyeY(), 0.001f);
        assertEquals(10.0f, camera.getEyeZ(), 0.001f);
    }

    @Test
    @DisplayName("Reset restores camera to default North-facing orientation and distance")
    void testReset() {
        SceneCamera camera = new SceneCamera();
        camera.rotate(120.0f, 30.0f);
        camera.zoom(15.0f);

        camera.reset();

        assertEquals(SceneCamera.DEFAULT_YAW, camera.getYaw(), 0.001f);
        assertEquals(SceneCamera.DEFAULT_PITCH, camera.getPitch(), 0.001f);
        assertEquals(SceneCamera.DEFAULT_DISTANCE, camera.getDistance(), 0.001f);
    }

    @Test
    @DisplayName("Default third-person camera is placed directly behind character with player facing away")
    void testDefaultThirdPersonCameraBehindCharacter() {
        SceneCamera camera = new SceneCamera();
        float charX = 0.0f, charY = 0.0f, charZ = 0.0f;
        float charYaw = 0.0f;

        camera.setTarget(charX, charY, charZ);
        camera.setYaw(0.0f);
        camera.setPitch(25.0f);
        camera.setDistance(6.0f);

        float charFacingX = (float) Math.sin(Math.toRadians(charYaw));
        float charFacingZ = (float) Math.cos(Math.toRadians(charYaw));
        assertEquals(charFacingX, camera.getForwardX(), 0.001f);
        assertEquals(charFacingZ, camera.getForwardZ(), 0.001f);

        float horizDist = 6.0f * (float) Math.cos(Math.toRadians(25.0));
        float vertDist = 6.0f * (float) Math.sin(Math.toRadians(25.0));
        assertEquals(charX, camera.getEyeX(), 0.001f);
        assertEquals(charZ - horizDist, camera.getEyeZ(), 0.001f);
        assertEquals(charY - 1.0f - vertDist, camera.getEyeY(), 0.001f);

        float dx = camera.getEyeX() - camera.getTargetX();
        float dy = camera.getEyeY() - (camera.getTargetY() - 1.0f);
        float dz = camera.getEyeZ() - camera.getTargetZ();
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        assertEquals(6.0f, dist, 0.001f);

        float dot = ((-dx) / dist) * charFacingX + ((-dz) / dist) * charFacingZ;
        assertTrue(dot > 0.8f);
    }

    @Test
    @DisplayName("Orbiting camera 360 degrees traces an exact circular trajectory around character")
    void testFull360OrbitCircleGeometry() {
        SceneCamera camera = new SceneCamera();
        camera.setTarget(5.0f, 2.0f, -10.0f);
        camera.setPitch(30.0f);
        camera.setDistance(8.0f);

        float expectedRadius = 8.0f * (float) Math.cos(Math.toRadians(30.0));
        float expectedEyeY = 2.0f - 1.0f - 8.0f * (float) Math.sin(Math.toRadians(30.0));

        for (int angleDeg = 0; angleDeg <= 360; angleDeg += 15) {
            camera.setYaw((float) angleDeg);

            assertEquals(expectedEyeY, camera.getEyeY(), 0.001f);

            float dx = camera.getEyeX() - camera.getTargetX();
            float dz = camera.getEyeZ() - camera.getTargetZ();
            assertEquals(expectedRadius, (float) Math.hypot(dx, dz), 0.001f);

            float dy = camera.getEyeY() - (camera.getTargetY() - 1.0f);
            assertEquals(8.0f, (float) Math.sqrt(dx * dx + dy * dy + dz * dz), 0.001f);
        }
    }

    @Test
    @DisplayName("Chase camera maintains identical behind-the-back alignment across all cardinal directions")
    void testChaseCameraAlignmentInAllCardinalDirections() {
        SceneCamera camera = new SceneCamera();
        camera.setTarget(0.0f, 0.0f, 0.0f);
        camera.setPitch(20.0f);
        camera.setDistance(7.0f);

        float[][] cardinals = new float[][]{
                {0.0f,   0.0f,  1.0f},
                {90.0f,  1.0f,  0.0f},
                {180.0f, 0.0f, -1.0f},
                {270.0f,-1.0f,  0.0f}
        };

        float horizDist = 7.0f * (float) Math.cos(Math.toRadians(20.0));

        for (float[] dir : cardinals) {
            float facingDeg = dir[0];
            float fwdX = dir[1];
            float fwdZ = dir[2];

            camera.setYaw(facingDeg);
            assertEquals(fwdX, camera.getForwardX(), 0.001f);
            assertEquals(fwdZ, camera.getForwardZ(), 0.001f);

            assertEquals(-fwdX * horizDist, camera.getEyeX(), 0.001f);
            assertEquals(-fwdZ * horizDist, camera.getEyeZ(), 0.001f);

            float toTargetX = camera.getTargetX() - camera.getEyeX();
            float toTargetZ = camera.getTargetZ() - camera.getEyeZ();
            float toTargetLen = (float) Math.hypot(toTargetX, toTargetZ);
            assertEquals(fwdX, toTargetX / toTargetLen, 0.001f);
            assertEquals(fwdZ, toTargetZ / toTargetLen, 0.001f);
        }
    }

    @Test
    @DisplayName("Pitch elevation angles smoothly adjust camera eye height and tilt angle")
    void testPitchElevationInvariants() {
        SceneCamera camera = new SceneCamera();
        camera.setTarget(0.0f, 0.0f, 0.0f);
        camera.setDistance(10.0f);

        camera.setPitch(0.0f);
        assertEquals(-1.0f, camera.getEyeY(), 0.001f);
        assertEquals(10.0f, Math.hypot(camera.getEyeX(), camera.getEyeZ()), 0.001f);

        camera.setPitch(45.0f);
        float expectedY45 = -1.0f - 10.0f * (float) Math.sin(Math.toRadians(45.0));
        float expectedXZ45 = 10.0f * (float) Math.cos(Math.toRadians(45.0));
        assertEquals(expectedY45, camera.getEyeY(), 0.001f);
        assertEquals(expectedXZ45, Math.hypot(camera.getEyeX(), camera.getEyeZ()), 0.001f);

        camera.setPitch(-20.0f);
        float expectedYNeg20 = -1.0f - 10.0f * (float) Math.sin(Math.toRadians(-20.0));
        assertEquals(expectedYNeg20, camera.getEyeY(), 0.001f);
        assertTrue(camera.getEyeY() > -1.0f);
        assertTrue((camera.getTargetY() - 1.0f) - camera.getEyeY() < 0.0f);
    }

    @Test
    @DisplayName("applyCollisionClamp pulls camera eye in front of a vertical wall while preserving desired distance")
    void testCollisionClampPullsEyeInFrontOfWall() {
        List<CollisionTriangle> wallTris = List.of(
                tri(-10f, -10f, -3f, 10f, -10f, -3f, 10f, 5f, -3f, 0f, 0f, 1f, 0x40),
                tri(-10f, -10f, -3f, 10f, 5f, -3f, -10f, 5f, -3f, 0f, 0f, 1f, 0x40)
        );
        ZoneCollisionSystem collisionSystem = singleObjectCollision(wallTris);

        SceneCamera camera = new SceneCamera();
        camera.setTarget(0.0f, 0.0f, 0.0f);
        camera.setYaw(0.0f);   // Looking North (+Z), eye starts South (-Z)
        camera.setPitch(0.0f);
        camera.setDistance(10.0f);

        camera.applyCollisionClamp(collisionSystem);

        assertEquals(10.0f, camera.getDistance(), 0.001f, "Desired boom distance must be preserved");
        float clampedDistance = (float) Math.hypot(camera.getTargetX() - camera.getEyeX(), camera.getTargetZ() - camera.getEyeZ());
        assertEquals(3.0f - SceneCamera.CAMERA_COLLISION_MARGIN, clampedDistance, 0.01f);
        assertTrue(camera.getEyeZ() > -3.0f, "Camera eye must be pulled in front of z=-3 wall: eyeZ=" + camera.getEyeZ());
    }

    @Test
    @DisplayName("applyCollisionClamp prevents camera eye from dropping beneath the floor surface")
    void testCollisionClampPreventsUndergroundEye() {
        // Upward floor at y = 0 (-Y = Up in native FFXI)
        List<CollisionTriangle> floorTris = List.of(
                tri(-20f, 0f, -20f, 20f, 0f, -20f, 20f, 0f, 20f, 0f, -1f, 0f, 0),
                tri(-20f, 0f, -20f, 20f, 0f, 20f, -20f, 0f, 20f, 0f, -1f, 0f, 0)
        );
        ZoneCollisionSystem collisionSystem = singleObjectCollision(floorTris);

        SceneCamera camera = new SceneCamera();
        camera.setTarget(0.0f, 0.0f, 0.0f);
        camera.setYaw(0.0f);
        camera.setPitch(-45.0f); // Unclamped eyeY would drop positive (+Y = underground)
        camera.setDistance(6.0f);
        assertTrue(camera.getEyeY() > 0.0f, "Unclamped negative pitch should place eye underground");

        camera.applyCollisionClamp(collisionSystem);

        assertTrue(camera.getEyeY() <= -SceneCamera.CAMERA_COLLISION_MARGIN + 0.001f,
                "Clamped eyeY must remain at or above floor margin (-Y=Up), was " + camera.getEyeY());
    }

    @Test
    @DisplayName("SceneCamera computes view and projection matrices in third-person mode (North=+Z, East=+X)")
    void testSceneCameraThirdPersonProjectionAndView() {
        SceneCamera camera = new SceneCamera();
        camera.setTarget(10.0f, 2.0f, -20.0f);
        camera.setYaw(90.0f);
        camera.setPitch(30.0f);
        camera.setDistance(10.0f);

        float aspect = 16.0f / 9.0f;
        org.joml.Matrix4f proj = camera.getProjectionMatrix(aspect);
        org.joml.Matrix4f view = camera.getViewMatrix();

        float expectedF = 1.0f / (float) Math.tan(Math.toRadians(SceneCamera.DEFAULT_FOV) * 0.5);
        assertEquals(expectedF / aspect, proj.m00(), 1e-4f);
        assertEquals(expectedF, proj.m11(), 1e-4f);
        assertEquals(-1.0f, proj.m23(), 1e-4f);

        org.joml.Vector4f targetClip = new org.joml.Vector4f(10.0f, 2.0f - 1.0f, -20.0f, 1.0f)
                .mul(view);
        assertEquals(0.0f, targetClip.x, 1e-3f);
        assertEquals(0.0f, targetClip.y, 1e-3f);
        assertTrue(targetClip.z < 0.0f, "Target must sit in front of camera (-Z view space)");
        assertTrue(camera.getEyeX() < camera.getTargetX());
        assertEquals(1.0f, camera.getForwardX(), 1e-4f);
        assertEquals(0.0f, camera.getForwardZ(), 1e-4f);
    }

    @Test
    @DisplayName("applyGamepadInput orbits yaw and pitch with right stick, zooms with D-pad, and resets on R3")
    void testApplyGamepadInputOrbitZoomAndReset() {
        SceneCamera camera = new SceneCamera();

        // Disconnected snapshot must not alter camera
        camera.applyGamepadInput(GamepadSnapshot.DISCONNECTED, 0.5f);
        assertEquals(SceneCamera.DEFAULT_YAW, camera.getYaw(), 1e-4f);
        assertEquals(SceneCamera.DEFAULT_PITCH, camera.getPitch(), 1e-4f);
        assertEquals(SceneCamera.DEFAULT_DISTANCE, camera.getDistance(), 1e-4f);

        // Orbit right (+0.5) and up (+0.25) while zooming in for 0.2s
        GamepadSnapshot orbitAndZoomIn = new GamepadSnapshot(
                true, 0, "Test Pad", true,
                0f, 0f, 0.5f, 0.25f,
                0f, 0f,
                false, false,
                true, false,
                false,
                false, false,
                false, false
        );
        camera.applyGamepadInput(orbitAndZoomIn, 0.2f);
        assertEquals(SceneCamera.DEFAULT_YAW + 0.5f * SceneCamera.GAMEPAD_TURN_SPEED * 0.2f, camera.getYaw(), 1e-3f);
        assertEquals(SceneCamera.DEFAULT_PITCH + 0.25f * SceneCamera.GAMEPAD_PITCH_SPEED * 0.2f, camera.getPitch(), 1e-3f);
        assertEquals(SceneCamera.DEFAULT_DISTANCE - SceneCamera.GAMEPAD_ZOOM_SPEED * 0.2f, camera.getDistance(), 1e-3f);

        // Zoom out for 0.3s
        float distBeforeOut = camera.getDistance();
        GamepadSnapshot zoomOut = new GamepadSnapshot(
                true, 0, "Test Pad", true,
                0f, 0f, 0f, 0f,
                0f, 0f,
                false, false,
                false, true,
                false,
                false, false,
                false, false
        );
        camera.applyGamepadInput(zoomOut, 0.3f);
        assertEquals(distBeforeOut + SceneCamera.GAMEPAD_ZOOM_SPEED * 0.3f, camera.getDistance(), 1e-3f);

        // R3 resets camera back to defaults even when right stick is deflected on the same frame
        GamepadSnapshot resetSnap = new GamepadSnapshot(
                true, 0, "Test Pad", true,
                0f, 0f, 1.0f, 1.0f,
                0f, 0f,
                false, false,
                false, false,
                true,
                false, false,
                false, false
        );
        camera.applyGamepadInput(resetSnap, 0.2f);
        assertEquals(SceneCamera.DEFAULT_YAW, camera.getYaw(), 1e-4f);
        assertEquals(SceneCamera.DEFAULT_PITCH, camera.getPitch(), 1e-4f);
        assertEquals(SceneCamera.DEFAULT_DISTANCE, camera.getDistance(), 1e-4f);
    }
}

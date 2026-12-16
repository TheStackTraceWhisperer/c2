package catalyst.client.engine.scene;

import catalyst.client.engine.camera.CameraMode;
import catalyst.client.engine.camera.FirstPersonCameraController;
import catalyst.client.engine.camera.SceneCamera;
import catalyst.domain.time.VanadielTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneCameraModesTest {

    @Test
    @DisplayName("SceneCamera switches between THIRD_PERSON, FIRST_PERSON, and LOCK_ON modes")
    void testModeSwitchingAndLockTarget() {
        SceneCamera camera = new SceneCamera();
        assertEquals(CameraMode.THIRD_PERSON, camera.getMode());
        assertFalse(camera.isFirstPerson());
        assertFalse(camera.isLockedOn());

        camera.toggleFirstPerson();
        assertEquals(CameraMode.FIRST_PERSON, camera.getMode());
        assertTrue(camera.isFirstPerson());

        camera.toggleFirstPerson();
        assertEquals(CameraMode.THIRD_PERSON, camera.getMode());
        assertFalse(camera.isFirstPerson());

        camera.setLockTarget(0.0f, 0.0f, 10.0f, true);
        assertEquals(CameraMode.LOCK_ON, camera.getMode());
        assertTrue(camera.isLockedOn());

        camera.setLockTarget(0.0f, 0.0f, 10.0f, false);
        assertEquals(CameraMode.THIRD_PERSON, camera.getMode());
        assertFalse(camera.isLockedOn());
    }

    @Test
    @DisplayName("WorldScene.update updates 1P alpha fade and hides localPlayerActor when alpha <= 0.01f")
    void testWorldSceneFirstPersonAlphaAndVisibility() {
        SceneCamera camera = new SceneCamera();
        try (WorldScene scene = new WorldScene(camera)) {
            SceneActor player = new SceneActor(1L, "Aldo", SceneActor.ActorType.PLAYER);
            player.setPosition(10.0f, 0.0f, 20.0f);
            scene.setLocalPlayer(player);

            SceneActor npc = new SceneActor(2L, "Kupipi", SceneActor.ActorType.NPC);
            npc.setPosition(10.0f, 0.0f, 26.0f);
            scene.addActor(npc);

            assertTrue(WorldSceneRenderer.shouldRenderActor(player, player, camera));
            camera.setMode(CameraMode.FIRST_PERSON);

            for (int i = 0; i < 20; i++) {
                scene.update(1.0f / 60.0f, VanadielTime.now());
            }

            assertTrue(camera.getLocalPlayerAlpha() <= 0.01f, "1P alpha must fade <= 0.01: " + camera.getLocalPlayerAlpha());
            assertEquals(-FirstPersonCameraController.EYE_HEIGHT_ABOVE_FEET, camera.getEyeY(), 1e-4f);
            assertFalse(WorldSceneRenderer.shouldRenderActor(player, player, camera),
                    "Local player actor must be hidden when localPlayerAlpha <= 0.01f");
            assertTrue(WorldSceneRenderer.shouldRenderActor(npc, player, camera),
                    "Other actors must remain visible while local player is in 1P");

            camera.toggleFirstPerson();
            for (int i = 0; i < 20; i++) {
                scene.update(1.0f / 60.0f, VanadielTime.now());
            }
            assertEquals(1.0f, camera.getLocalPlayerAlpha(), 1e-3f);
            assertTrue(WorldSceneRenderer.shouldRenderActor(player, player, camera));
        }
    }

    @Test
    @DisplayName("WorldScene.update drives LOCK_ON framing toward target")
    void testWorldSceneLockOnModeUpdate() {
        SceneCamera camera = new SceneCamera();
        try (WorldScene scene = new WorldScene(camera)) {
            SceneActor player = new SceneActor(1L, "Aldo", SceneActor.ActorType.PLAYER);
            player.setPosition(0.0f, 0.0f, 0.0f);
            scene.setLocalPlayer(player);

            camera.setLockTarget(10.0f, 0.0f, 0.0f, true);
            for (int i = 0; i < 10; i++) {
                scene.update(1.0f / 60.0f, VanadielTime.now());
            }
            assertEquals(CameraMode.LOCK_ON, camera.getMode());
            assertTrue(camera.getLookX() > 2.0f, "Lock-on lookX must ease toward target at x=10: " + camera.getLookX());
        }
    }
}

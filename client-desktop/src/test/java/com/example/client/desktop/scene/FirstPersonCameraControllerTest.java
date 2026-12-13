package com.example.client.desktop.scene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FirstPersonCameraControllerTest {

    @Test
    @DisplayName("First-person eye sits at ~1.6m above feet (-Y = Up) and clamps pitch within [-80, 80]")
    void testEyeHeightAndPitchClamp() {
        FirstPersonCameraController controller = new FirstPersonCameraController();
        CameraRigState state = new CameraRigState();

        var high = controller.computeView(state, 5.0f, 2.0f, -3.0f, 90.0f, 95.0f);
        assertEquals(5.0f, high.eyeX(), 1e-4f);
        assertEquals(2.0f - FirstPersonCameraController.EYE_HEIGHT_ABOVE_FEET, high.eyeY(), 1e-4f);
        assertEquals(-3.0f, high.eyeZ(), 1e-4f);
        assertEquals(FirstPersonCameraController.MAX_PITCH, high.clampedPitch(), 1e-4f);
        assertTrue(high.lookX() > high.eyeX(), "Yaw 90 deg must look toward +X East");

        var low = controller.computeView(state, 0.0f, 0.0f, 0.0f, 0.0f, -120.0f);
        assertEquals(FirstPersonCameraController.MIN_PITCH, low.clampedPitch(), 1e-4f);
        assertTrue(low.lookZ() > low.eyeZ(), "Yaw 0 deg must look toward +Z North");
    }

    @Test
    @DisplayName("localPlayerAlpha fades out at 0.0625/tick in 1P and back to 1.0 on exit")
    void testAlphaFadeOutAndIn() {
        FirstPersonCameraController controller = new FirstPersonCameraController();
        CameraRigState state = new CameraRigState();
        float dt = 1.0f / 60.0f;

        assertEquals(1.0f, state.getLocalPlayerAlpha(), 1e-4f);
        for (int i = 0; i < 8; i++) {
            controller.stepAlphaFade(state, true, dt);
        }
        assertEquals(0.5f, state.getLocalPlayerAlpha(), 1e-3f);

        for (int i = 0; i < 8; i++) {
            controller.stepAlphaFade(state, true, dt);
        }
        assertEquals(0.0f, state.getLocalPlayerAlpha(), 1e-4f);

        CameraMode returnMode = controller.exitToThirdPerson(state);
        assertEquals(CameraMode.THIRD_PERSON, returnMode);
        assertTrue(state.getActualDistance() <= SceneCamera.MIN_COLLISION_DISTANCE + 1e-4f);
        assertEquals(CameraRigState.FIRST_PERSON_UNLOCK_TICKS, state.getUnlockHoldTicks(), 1e-4f);

        for (int i = 0; i < 16; i++) {
            controller.stepAlphaFade(state, false, dt);
        }
        assertEquals(1.0f, state.getLocalPlayerAlpha(), 1e-4f);
    }
}

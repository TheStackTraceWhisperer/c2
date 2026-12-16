package catalyst.client.desktop.state;

import catalyst.client.engine.input.GamepadSnapshot;
import catalyst.client.sdk.prediction.MovementInput;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameplayInputSamplerTest {

    private static GamepadSnapshot connectedGamepad(
            float moveX,
            float moveY,
            float leftTrigger,
            boolean jumpPressed,
            boolean strafeLeft,
            boolean strafeRight
    ) {
        return new GamepadSnapshot(
                true,
                0,
                "Test Pad",
                true,
                moveX,
                moveY,
                0.0f,
                0.0f,
                leftTrigger,
                0.0f,
                jumpPressed,
                false,
                false,
                false,
                false,
                strafeLeft,
                strafeRight,
                false,
                false
        );
    }

    @Test
    void combineKeyboardOnlyWithDisconnectedGamepad() {
        MovementInput input = GameplayInputSampler.combine(
                true, false, false, true, true, true, false, GamepadSnapshot.DISCONNECTED
        );
        assertEquals(1.0f, input.forward(), 1e-6f);
        assertEquals(1.0f, input.strafe(), 1e-6f);
        assertTrue(input.jump());
        assertTrue(input.strafing());
    }

    @Test
    void opposingKeyboardKeysCancelOut() {
        MovementInput input = GameplayInputSampler.combine(
                true, true, true, true, false, false, false, null
        );
        assertEquals(0.0f, input.forward(), 1e-6f);
        assertEquals(0.0f, input.strafe(), 1e-6f);
        assertFalse(input.jump());
        assertFalse(input.strafing());
    }

    @Test
    void uiWantsMouseSuppressesRightMouseStrafingButNotGamepadTrigger() {
        MovementInput mouseSuppressed = GameplayInputSampler.combine(
                false, false, false, false, false, true, true, GamepadSnapshot.DISCONNECTED
        );
        assertFalse(mouseSuppressed.strafing());

        GamepadSnapshot pad = connectedGamepad(0.0f, 0.0f, 0.75f, false, false, false);
        MovementInput gamepadTriggerActive = GameplayInputSampler.combine(
                false, false, false, false, false, true, true, pad
        );
        assertTrue(gamepadTriggerActive.strafing());
    }

    @Test
    void leftTriggerMustExceedHalfToEnableStrafing() {
        GamepadSnapshot atThreshold = connectedGamepad(0.0f, 0.0f, 0.5f, false, false, false);
        assertFalse(GameplayInputSampler.combine(false, false, false, false, false, false, false, atThreshold).strafing());

        GamepadSnapshot aboveThreshold = connectedGamepad(0.0f, 0.0f, 0.51f, false, false, false);
        assertTrue(GameplayInputSampler.combine(false, false, false, false, false, false, false, aboveThreshold).strafing());
    }

    @Test
    void combineAddsKeyboardAndConnectedGamepadAxesAndButtons() {
        GamepadSnapshot pad = connectedGamepad(-0.25f, 0.6f, 0.0f, true, false, true);
        MovementInput input = GameplayInputSampler.combine(
                true, false, false, false, false, false, false, pad
        );
        assertEquals(1.6f, input.forward(), 1e-6f);
        assertEquals(0.75f, input.strafe(), 1e-6f);
        assertTrue(input.jump());
        assertFalse(input.strafing());

        GamepadSnapshot strafeLeftPad = connectedGamepad(0.0f, 0.0f, 0.0f, false, true, false);
        MovementInput left = GameplayInputSampler.combine(
                false, true, false, false, false, false, false, strafeLeftPad
        );
        assertEquals(-1.0f, left.forward(), 1e-6f);
        assertEquals(-1.0f, left.strafe(), 1e-6f);
    }

    @Test
    void sampleReturnsZeroWhenGameplayInputDisallowedAndPollsGamepadWithoutWindow() {
        GamepadSnapshot pad = connectedGamepad(0.4f, 0.8f, 0.9f, true, false, false);

        assertEquals(MovementInput.ZERO, GameplayInputSampler.sample(0L, false, false, pad));

        MovementInput sampled = GameplayInputSampler.sample(0L, true, false, pad);
        assertEquals(0.8f, sampled.forward(), 1e-6f);
        assertEquals(0.4f, sampled.strafe(), 1e-6f);
        assertTrue(sampled.jump());
        assertTrue(sampled.strafing());
    }
}

package catalyst.client.engine.input;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.*;

class GamepadMathTest {

    @Test
    @DisplayName("Radial deadzone zeroes centered and sub-threshold stick deflections including diagonals")
    void radialDeadzoneZeroesSubThresholdDeflections() {
        assertEquals(GamepadMath.Stick2D.ZERO, GamepadMath.processStick(0.0f, 0.0f));
        assertEquals(GamepadMath.Stick2D.ZERO, GamepadMath.processStick(0.14f, 0.0f));
        assertEquals(GamepadMath.Stick2D.ZERO, GamepadMath.processStick(0.0f, -0.15f));
        // Diagonal (0.10, 0.10) has radial magnitude ~0.1414 <= 0.15
        assertEquals(GamepadMath.Stick2D.ZERO, GamepadMath.processStick(0.10f, 0.10f));
    }

    @Test
    @DisplayName("Stick Y axis is negated so pushing up (GLFW -1) produces +1 forward and down (+1) produces -1")
    void stickYAxisNegatedForForwardUp() {
        GamepadMath.Stick2D up = GamepadMath.processStick(0.0f, -1.0f);
        assertEquals(0.0f, up.x(), 1e-4f);
        assertEquals(1.0f, up.y(), 1e-4f);

        GamepadMath.Stick2D down = GamepadMath.processStick(0.0f, 1.0f);
        assertEquals(0.0f, down.x(), 1e-4f);
        assertEquals(-1.0f, down.y(), 1e-4f);

        GamepadMath.Stick2D right = GamepadMath.processStick(1.0f, 0.0f);
        assertEquals(1.0f, right.x(), 1e-4f);
        assertEquals(0.0f, right.y(), 1e-4f);
    }

    @Test
    @DisplayName("Response curve yields gentle walk at partial deflection and unit-clamped run at outer deadzone")
    void responseCurveWalkToRunAndOuterClamp() {
        GamepadMath.Stick2D gentle = GamepadMath.processStick(0.0f, -0.40f);
        GamepadMath.Stick2D strong = GamepadMath.processStick(0.0f, -0.75f);
        GamepadMath.Stick2D full = GamepadMath.processStick(0.0f, -0.95f);

        assertTrue(gentle.y() > 0.0f && gentle.y() < 0.30f, "Subtle deflection should produce slow walk speed");
        assertTrue(strong.y() > gentle.y() && strong.y() < 1.0f, "Higher deflection should increase monotonically");
        assertEquals(1.0f, full.y(), 1e-4f, "Outer deadzone (0.95) must reach full 1.0 magnitude");

        // Corner diagonal (1.0, -1.0) must clamp to unit circle magnitude 1.0 while preserving 45-degree angle
        GamepadMath.Stick2D diag = GamepadMath.processStick(1.0f, -1.0f);
        float diagMag = (float) Math.hypot(diag.x(), diag.y());
        assertEquals(1.0f, diagMag, 1e-4f);
        assertEquals(diag.x(), diag.y(), 1e-4f);
    }

    @Test
    @DisplayName("Non-finite stick axes are safely sanitized to zero")
    void nonFiniteStickInputsSanitized() {
        GamepadMath.Stick2D nanStick = GamepadMath.processStick(Float.NaN, Float.POSITIVE_INFINITY);
        assertEquals(0.0f, nanStick.x(), 1e-6f);
        assertEquals(0.0f, nanStick.y(), 1e-6f);
    }

    @Test
    @DisplayName("Trigger normalization guards against Linux evdev/xpad untouched 0.0f quirk")
    void triggerNormalizationGuardsUntouchedZeroQuirk() {
        // Untouched Linux evdev/xpad reports 0.0f -> must stay unactivated and read 0.0f (NOT 0.5f)
        boolean activated = GamepadMath.isTriggerActivated(0.0f, false);
        assertFalse(activated);
        assertEquals(0.0f, GamepadMath.normalizeTrigger(0.0f, activated), 1e-6f);

        // Non-finite values must not falsely activate
        assertFalse(GamepadMath.isTriggerActivated(Float.NaN, false));
        assertEquals(0.0f, GamepadMath.normalizeTrigger(Float.NaN, true), 1e-6f);

        // Standard GLFW released state (-1.0f) activates immediately and normalizes to 0.0f
        activated = GamepadMath.isTriggerActivated(-1.0f, false);
        assertTrue(activated);
        assertEquals(0.0f, GamepadMath.normalizeTrigger(-1.0f, activated), 1e-6f);

        // Once activated, 0.0f genuinely represents a half-pressed trigger
        float half = GamepadMath.normalizeTrigger(0.0f, activated);
        assertTrue(half > 0.40f && half < 0.55f, "Activated mid-trigger should read ~0.47, was " + half);

        // Full pull (+1.0f) normalizes to 1.0f
        assertEquals(1.0f, GamepadMath.normalizeTrigger(1.0f, activated), 1e-6f);
    }

    @Test
    @DisplayName("Raw joystick fallback handles null and truncated buffers without out-of-bounds access")
    void rawJoystickFallbackHandlesNullAndTruncatedBuffers() {
        GamepadBackend.RawPollData allNull = GamepadMath.mapRawJoystick(2, null, null, null, null);
        assertEquals(2, allNull.joystickId());
        assertEquals("Joystick #3", allNull.name());
        assertFalse(allNull.mappedGamepad());
        assertEquals(0.0f, allNull.leftX(), 1e-6f);
        assertEquals(0.0f, allNull.rightY(), 1e-6f);
        assertFalse(allNull.jumpPressed());
        assertFalse(allNull.zoomIn());

        // Truncated buffers: only 2 axes, 1 button, 0 hats
        FloatBuffer shortAxes = FloatBuffer.wrap(new float[]{0.5f, -0.75f});
        ByteBuffer shortButtons = ByteBuffer.wrap(new byte[]{(byte) GLFW.GLFW_PRESS});
        ByteBuffer emptyHats = ByteBuffer.allocate(0);

        GamepadBackend.RawPollData partial = GamepadMath.mapRawJoystick(
                0, "Generic Pad", shortAxes, shortButtons, emptyHats
        );
        assertEquals("Generic Pad", partial.name());
        assertEquals(0.5f, partial.leftX(), 1e-6f);
        assertEquals(-0.75f, partial.leftY(), 1e-6f);
        assertEquals(0.0f, partial.rightX(), 1e-6f);
        assertEquals(0.0f, partial.rightY(), 1e-6f);
        assertTrue(partial.jumpPressed());
        assertFalse(partial.strafeLeft());
        assertFalse(partial.cameraResetPressed());
        assertFalse(partial.zoomIn());
    }

    @Test
    @DisplayName("Raw joystick fallback maps 6-axis and 4-axis layouts, buttons, and hat zoom")
    void rawJoystickFallbackMapsFullAndFourAxisLayouts() {
        // 6-axis layout: LX, LY, LT, RX, RY, RT
        FloatBuffer sixAxes = FloatBuffer.wrap(new float[]{0.2f, -0.8f, -1.0f, 0.6f, -0.4f, 1.0f});
        byte[] buttons11 = new byte[11];
        buttons11[0] = (byte) GLFW.GLFW_PRESS;  // Jump
        buttons11[4] = (byte) GLFW.GLFW_PRESS;  // Strafe Left
        buttons11[6] = (byte) GLFW.GLFW_PRESS;  // Toggle Map
        buttons11[10] = (byte) GLFW.GLFW_PRESS; // R3 SceneCamera Reset
        ByteBuffer hatUp = ByteBuffer.wrap(new byte[]{(byte) GLFW.GLFW_HAT_UP});

        GamepadBackend.RawPollData six = GamepadMath.mapRawJoystick(
                1, "Raw 6-Axis", sixAxes, ByteBuffer.wrap(buttons11), hatUp
        );
        assertEquals(0.2f, six.leftX(), 1e-6f);
        assertEquals(-0.8f, six.leftY(), 1e-6f);
        assertEquals(-1.0f, six.leftTrigger(), 1e-6f);
        assertEquals(0.6f, six.rightX(), 1e-6f);
        assertEquals(-0.4f, six.rightY(), 1e-6f);
        assertEquals(1.0f, six.rightTrigger(), 1e-6f);
        assertTrue(six.jumpPressed());
        assertTrue(six.strafeLeft());
        assertFalse(six.strafeRight());
        assertTrue(six.toggleMapPressed());
        assertFalse(six.toggleEquipDebugPressed());
        assertTrue(six.cameraResetPressed());
        assertTrue(six.zoomIn());
        assertFalse(six.zoomOut());

        // 4-axis + 10-button layout: LX, LY, RX, RY and button 9 = R3
        FloatBuffer fourAxes = FloatBuffer.wrap(new float[]{-0.5f, 0.5f, 0.9f, -0.9f});
        byte[] buttons10 = new byte[10];
        buttons10[5] = (byte) GLFW.GLFW_PRESS; // Strafe Right
        buttons10[7] = (byte) GLFW.GLFW_PRESS; // Toggle Equip Debug
        buttons10[9] = (byte) GLFW.GLFW_PRESS; // R3 SceneCamera Reset on 10-button pad
        ByteBuffer hatDown = ByteBuffer.wrap(new byte[]{(byte) GLFW.GLFW_HAT_DOWN});

        GamepadBackend.RawPollData four = GamepadMath.mapRawJoystick(
                3, "Raw 4-Axis", fourAxes, ByteBuffer.wrap(buttons10), hatDown
        );
        assertEquals(0.9f, four.rightX(), 1e-6f);
        assertEquals(-0.9f, four.rightY(), 1e-6f);
        assertEquals(0.0f, four.leftTrigger(), 1e-6f);
        assertTrue(four.strafeRight());
        assertTrue(four.toggleEquipDebugPressed());
        assertTrue(four.cameraResetPressed());
        assertFalse(four.zoomIn());
        assertTrue(four.zoomOut());
    }
}

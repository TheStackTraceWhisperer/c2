package com.example.client.desktop.input;

import org.lwjgl.glfw.GLFW;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Pure math and safe buffer-extraction helpers for controller analog sticks, triggers,
 * and unmapped raw-joystick fallback.
 */
public final class GamepadMath {

    public static final float INNER_DEADZONE = 0.15f;
    public static final float OUTER_DEADZONE = 0.95f;
    public static final float RESPONSE_EXPONENT = 1.6f;
    public static final float TRIGGER_DEADZONE = 0.05f;
    public static final float TRIGGER_ACTIVATION_EPSILON = 1e-4f;

    public record Stick2D(float x, float y) {
        public static final Stick2D ZERO = new Stick2D(0.0f, 0.0f);
    }

    private GamepadMath() {}

    /**
     * Applies scaled radial deadzone ({@value #INNER_DEADZONE}..{@value #OUTER_DEADZONE}),
     * smooth response curve, unit-circle clamping, and GLFW Y-axis negation so pushing
     * a stick UP ({@code rawY = -1.0f}) produces {@code +1.0f} forward.
     */
    public static Stick2D processStick(float rawX, float rawY) {
        float x = Float.isFinite(rawX) ? rawX : 0.0f;
        float y = Float.isFinite(rawY) ? -rawY : 0.0f;

        float magnitude = (float) Math.hypot(x, y);
        if (magnitude <= INNER_DEADZONE || !Float.isFinite(magnitude)) {
            return Stick2D.ZERO;
        }

        float invMag = 1.0f / magnitude;
        float dirX = x * invMag;
        float dirY = y * invMag;

        float scaled = (magnitude - INNER_DEADZONE) / (OUTER_DEADZONE - INNER_DEADZONE);
        if (scaled >= 1.0f) {
            return new Stick2D(dirX, dirY);
        }

        float curved = (float) Math.pow(scaled, RESPONSE_EXPONENT);
        return new Stick2D(dirX * curved, dirY * curved);
    }

    /**
     * Tracks whether a trigger axis has moved away from the Linux {@code evdev}/{@code xpad}
     * untouched {@code 0.0f} idle state.
     *
     * <p>Standard GLFW triggers rest at {@code -1.0f} (immediately activating on frame 1 and
     * normalizing to {@code 0.0f}). Linux {@code evdev}/{@code xpad} drivers report exact
     * {@code 0.0f} until the trigger is physically moved; keeping {@code activated == false}
     * prevents falsely reporting a {@code 0.5f} half-press at rest.
     */
    public static boolean isTriggerActivated(float rawTrigger, boolean previouslyActivated) {
        if (previouslyActivated) {
            return true;
        }
        if (!Float.isFinite(rawTrigger)) {
            return false;
        }
        return Math.abs(rawTrigger) > TRIGGER_ACTIVATION_EPSILON;
    }

    /**
     * Normalizes a GLFW trigger axis from {@code [-1.0f, +1.0f]} into {@code [0.0f, 1.0f]}
     * with a small release deadzone, returning {@code 0.0f} until {@code activated} is true.
     */
    public static float normalizeTrigger(float rawTrigger, boolean activated) {
        if (!activated || !Float.isFinite(rawTrigger)) {
            return 0.0f;
        }
        float linear = (rawTrigger + 1.0f) * 0.5f;
        if (linear <= TRIGGER_DEADZONE) {
            return 0.0f;
        }
        if (linear >= 1.0f) {
            return 1.0f;
        }
        return (linear - TRIGGER_DEADZONE) / (1.0f - TRIGGER_DEADZONE);
    }

    /**
     * Bounds-checked axis read from a raw GLFW {@link FloatBuffer}.
     */
    private static float readAxis(FloatBuffer axes, int index) {
        if (axes == null || index < 0 || index >= axes.limit()) {
            return 0.0f;
        }
        float value = axes.get(index);
        return Float.isFinite(value) ? value : 0.0f;
    }

    /**
     * Bounds-checked button read from a raw GLFW {@link ByteBuffer}.
     */
    private static boolean readButton(ByteBuffer buttons, int index) {
        if (buttons == null || index < 0 || index >= buttons.limit()) {
            return false;
        }
        return buttons.get(index) == GLFW.GLFW_PRESS;
    }

    /**
     * Bounds-checked hat bitmask read from a raw GLFW {@link ByteBuffer}.
     */
    private static int readHat(ByteBuffer hats, int index) {
        if (hats == null || index < 0 || index >= hats.limit()) {
            return 0;
        }
        return hats.get(index) & 0xFF;
    }

    /**
     * Converts raw unmapped GLFW joystick buffers into {@link GamepadBackend.RawPollData}
     * with strict null and {@link java.nio.Buffer#limit()} bounds checks.
     */
    public static GamepadBackend.RawPollData mapRawJoystick(
            int joystickId,
            String name,
            FloatBuffer axes,
            ByteBuffer buttons,
            ByteBuffer hats
    ) {
        int axisCount = (axes != null) ? axes.limit() : 0;
        int buttonCount = (buttons != null) ? buttons.limit() : 0;

        float leftX = readAxis(axes, 0);
        float leftY = readAxis(axes, 1);

        float rightX;
        float rightY;
        float leftTrigger;
        float rightTrigger;
        if (axisCount >= 6) {
            // Standard 6-axis Linux xpad / PlayStation raw layout: LX, LY, LT, RX, RY, RT
            leftTrigger = readAxis(axes, 2);
            rightX = readAxis(axes, 3);
            rightY = readAxis(axes, 4);
            rightTrigger = readAxis(axes, 5);
        } else {
            // Generic 4-axis HID gamepad layout: LX, LY, RX, RY
            rightX = readAxis(axes, 2);
            rightY = readAxis(axes, 3);
            leftTrigger = 0.0f;
            rightTrigger = 0.0f;
        }

        boolean jumpPressed = readButton(buttons, 0);
        boolean strafeLeft = readButton(buttons, 4);
        boolean strafeRight = readButton(buttons, 5);
        boolean toggleMapPressed = readButton(buttons, 6);
        boolean toggleEquipDebugPressed = readButton(buttons, 7);
        boolean cameraResetPressed = (buttonCount > 10)
                ? readButton(buttons, 10)
                : readButton(buttons, 9);

        int hat0 = readHat(hats, 0);
        boolean zoomIn = (hat0 & GLFW.GLFW_HAT_UP) != 0;
        boolean zoomOut = (hat0 & GLFW.GLFW_HAT_DOWN) != 0;

        String safeName = (name == null || name.isBlank())
                ? ("Joystick #" + (joystickId + 1))
                : name;

        return new GamepadBackend.RawPollData(
                joystickId,
                safeName,
                false,
                leftX,
                leftY,
                rightX,
                rightY,
                leftTrigger,
                rightTrigger,
                jumpPressed,
                zoomIn,
                zoomOut,
                cameraResetPressed,
                strafeLeft,
                strafeRight,
                toggleMapPressed,
                toggleEquipDebugPressed
        );
    }
}

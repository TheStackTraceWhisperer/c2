package com.example.client.desktop.input;

/**
 * Hardware boundary for polling controller state and receiving hot-plug events.
 * Implemented in production by {@link GlfwGamepadBackend}.
 */
public interface GamepadBackend {

    @FunctionalInterface
    interface ConnectionListener {
        void onJoystickEvent(int joystickId, boolean connected);
    }

    /**
     * Raw (pre-deadzone, pre-Y-inversion, pre-trigger-normalization) controller poll sample.
     */
    record RawPollData(
            int joystickId,
            String name,
            boolean mappedGamepad,
            float leftX,
            float leftY,
            float rightX,
            float rightY,
            float leftTrigger,
            float rightTrigger,
            boolean jumpPressed,
            boolean zoomIn,
            boolean zoomOut,
            boolean cameraResetPressed,
            boolean strafeLeft,
            boolean strafeRight,
            boolean toggleMapPressed,
            boolean toggleEquipDebugPressed
    ) {}

    void initialize(ConnectionListener listener);

    /**
     * Polls the preferred joystick if still present, or falls back to the first present
     * mapped gamepad / raw joystick. Returns {@code null} when no controller is connected.
     */
    RawPollData poll(int preferredJoystickId);

    void dispose();
}

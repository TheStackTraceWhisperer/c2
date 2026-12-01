package com.example.client.desktop.input;

/**
 * Immutable per-frame snapshot of normalized controller/gamepad state produced by
 * {@link GamepadInputService}.
 *
 * <p>Axis conventions:
 * <ul>
 *   <li>{@code moveX} / {@code lookX}: {@code -1.0f} left to {@code +1.0f} right</li>
 *   <li>{@code moveY} / {@code lookY}: {@code -1.0f} down/backward to {@code +1.0f} up/forward (GLFW Y negated)</li>
 *   <li>{@code leftTrigger} / {@code rightTrigger}: {@code 0.0f} released to {@code 1.0f} fully pressed</li>
 * </ul>
 */
public record GamepadSnapshot(
        boolean connected,
        int joystickId,
        String name,
        boolean mappedGamepad,
        float moveX,
        float moveY,
        float lookX,
        float lookY,
        float leftTrigger,
        float rightTrigger,
        boolean jumpPressed,
        boolean jumpJustPressed,
        boolean zoomIn,
        boolean zoomOut,
        boolean cameraResetJustPressed,
        boolean strafeLeft,
        boolean strafeRight,
        boolean toggleMapJustPressed,
        boolean toggleEquipDebugJustPressed
) {

    public static final GamepadSnapshot DISCONNECTED = new GamepadSnapshot(
            false,
            -1,
            "",
            false,
            0.0f, 0.0f,
            0.0f, 0.0f,
            0.0f, 0.0f,
            false, false,
            false, false,
            false,
            false, false,
            false, false
    );

    public String statusSummary() {
        if (!connected) {
            return "No controller detected";
        }
        String label = (name == null || name.isBlank()) ? ("Controller #" + (joystickId + 1)) : name;
        return label + (mappedGamepad ? " [Mapped]" : " [Raw]");
    }
}

package com.example.client.desktop.state;

/**
 * Immutable combined movement input sampled from keyboard, mouse, and gamepad for one frame.
 */
public record MovementInput(
        float forward,
        float strafe,
        boolean jump,
        boolean strafing,
        boolean walkToggle,
        boolean autorunToggle
) {

    public static final MovementInput ZERO = new MovementInput(0.0f, 0.0f, false, false, false, false);

    public MovementInput(float forward, float strafe, boolean jump, boolean strafing) {
        this(forward, strafe, jump, strafing, false, false);
    }
}

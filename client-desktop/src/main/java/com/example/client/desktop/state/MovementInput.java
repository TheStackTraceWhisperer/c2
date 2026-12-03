package com.example.client.desktop.state;

/**
 * Immutable combined movement input sampled from keyboard, mouse, and gamepad for one frame.
 */
public record MovementInput(float forward, float strafe, boolean jump, boolean strafing) {

    public static final MovementInput ZERO = new MovementInput(0.0f, 0.0f, false, false);
}

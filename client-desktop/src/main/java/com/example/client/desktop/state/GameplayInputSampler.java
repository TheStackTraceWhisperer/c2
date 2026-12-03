package com.example.client.desktop.state;

import com.example.client.desktop.input.GamepadSnapshot;
import org.lwjgl.glfw.GLFW;

/**
 * Samples and combines keyboard/mouse and gamepad movement inputs into an immutable {@link MovementInput}.
 */
public final class GameplayInputSampler {

    private static final float TRIGGER_STRAFE_THRESHOLD = 0.5f;

    private GameplayInputSampler() {
    }

    /**
     * Polls GLFW keyboard/mouse state (when {@code allowGameplayInput} is true and {@code windowHandle != 0L})
     * and combines it with the current {@link GamepadSnapshot}.
     */
    public static MovementInput sample(
            long windowHandle,
            boolean allowGameplayInput,
            boolean uiWantsMouse,
            GamepadSnapshot gamepad
    ) {
        if (!allowGameplayInput) {
            return MovementInput.ZERO;
        }
        boolean keyW = false;
        boolean keyS = false;
        boolean keyA = false;
        boolean keyD = false;
        boolean keySpace = false;
        boolean rightMouseDown = false;
        if (windowHandle != 0L) {
            keyW = GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS;
            keyS = GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS;
            keyD = GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS;
            keyA = GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS;
            keySpace = GLFW.glfwGetKey(windowHandle, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
            rightMouseDown = GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        }
        return combine(keyW, keyS, keyA, keyD, keySpace, rightMouseDown, uiWantsMouse, gamepad);
    }

    /**
     * Purely combines discrete keyboard/mouse flags with a {@link GamepadSnapshot}.
     */
    public static MovementInput combine(
            boolean keyW,
            boolean keyS,
            boolean keyA,
            boolean keyD,
            boolean keySpace,
            boolean rightMouseDown,
            boolean uiWantsMouse,
            GamepadSnapshot gamepad
    ) {
        float forward = 0.0f;
        float strafe = 0.0f;
        if (keyW) {
            forward += 1.0f;
        }
        if (keyS) {
            forward -= 1.0f;
        }
        if (keyD) {
            strafe += 1.0f;
        }
        if (keyA) {
            strafe -= 1.0f;
        }
        boolean jump = keySpace;
        boolean strafing = !uiWantsMouse && rightMouseDown;

        if (gamepad != null && gamepad.connected()) {
            forward += gamepad.moveY();
            strafe += gamepad.moveX();
            if (gamepad.strafeRight()) {
                strafe += 1.0f;
            }
            if (gamepad.strafeLeft()) {
                strafe -= 1.0f;
            }
            jump |= gamepad.jumpPressed();
            strafing |= gamepad.leftTrigger() > TRIGGER_STRAFE_THRESHOLD;
        }
        return new MovementInput(forward, strafe, jump, strafing);
    }
}

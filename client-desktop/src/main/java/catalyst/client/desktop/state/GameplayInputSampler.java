package catalyst.client.desktop.state;

import catalyst.client.engine.input.GamepadSnapshot;
import catalyst.client.sdk.prediction.MovementInput;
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
        boolean walkToggle = false;
        boolean autorunToggle = false;
        if (windowHandle != 0L) {
            keyW = isKeyPressed(windowHandle, GLFW.GLFW_KEY_W);
            keyS = isKeyPressed(windowHandle, GLFW.GLFW_KEY_S);
            keyD = isKeyPressed(windowHandle, GLFW.GLFW_KEY_D);
            keyA = isKeyPressed(windowHandle, GLFW.GLFW_KEY_A);
            keySpace = isKeyPressed(windowHandle, GLFW.GLFW_KEY_SPACE);
            rightMouseDown = GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
            walkToggle = isKeyPressed(windowHandle, GLFW.GLFW_KEY_Z)
                    || isKeyPressed(windowHandle, GLFW.GLFW_KEY_KP_DIVIDE);
            autorunToggle = isKeyPressed(windowHandle, GLFW.GLFW_KEY_R)
                    || isKeyPressed(windowHandle, GLFW.GLFW_KEY_KP_7);
        }
        return combine(
                keyW, keyS, keyA, keyD, keySpace, rightMouseDown, uiWantsMouse, gamepad,
                walkToggle, autorunToggle
        );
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
        return combine(keyW, keyS, keyA, keyD, keySpace, rightMouseDown, uiWantsMouse, gamepad, false, false);
    }

    /**
     * Purely combines discrete keyboard/mouse flags, mode toggles, and a {@link GamepadSnapshot}.
     */
    public static MovementInput combine(
            boolean keyW,
            boolean keyS,
            boolean keyA,
            boolean keyD,
            boolean keySpace,
            boolean rightMouseDown,
            boolean uiWantsMouse,
            GamepadSnapshot gamepad,
            boolean walkToggle,
            boolean autorunToggle
    ) {
        float forward = (keyW ? 1.0f : 0.0f) - (keyS ? 1.0f : 0.0f);
        float strafe = (keyD ? 1.0f : 0.0f) - (keyA ? 1.0f : 0.0f);
        boolean jump = keySpace;
        boolean strafing = !uiWantsMouse && rightMouseDown;
        boolean autorun = autorunToggle;

        if (gamepad != null && gamepad.connected()) {
            forward += gamepad.moveY();
            strafe += gamepad.moveX();
            if (gamepad.strafeRight()) {
                strafe += 1.0f;
            }
            if (gamepad.strafeLeft()) {
                strafe -= 1.0f;
                autorun = true;
            }
            jump |= gamepad.jumpPressed();
            strafing |= gamepad.leftTrigger() > TRIGGER_STRAFE_THRESHOLD;
        }
        return new MovementInput(forward, strafe, jump, strafing, walkToggle, autorun);
    }

    private static boolean isKeyPressed(long windowHandle, int key) {
        return GLFW.glfwGetKey(windowHandle, key) == GLFW.GLFW_PRESS;
    }
}

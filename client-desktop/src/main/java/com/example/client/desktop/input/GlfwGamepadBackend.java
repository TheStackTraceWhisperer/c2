package com.example.client.desktop.input;

import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;
import org.lwjgl.glfw.GLFWJoystickCallback;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Production LWJGL 3.4.2 GLFW implementation of {@link GamepadBackend}.
 *
 * <p>Polls GLFW joysticks/gamepads directly (keeping {@code ImGuiConfigFlags.NavEnableGamepad}
 * disabled to avoid the {@code imgui-java-lwjgl3:1.86.11} NPE when slot 0 is unplugged).
 * Allocates and cleanly frees native {@link GLFWGamepadState} and {@link GLFWJoystickCallback}.
 */
@Slf4j
@Singleton
public class GlfwGamepadBackend implements GamepadBackend {

    private GLFWGamepadState gamepadState;
    private GLFWJoystickCallback joystickCallback;

    @Override
    public void initialize(ConnectionListener listener) {
        dispose();
        gamepadState = GLFWGamepadState.calloc();
        joystickCallback = GLFWJoystickCallback.create((jid, event) -> {
            if (listener != null) {
                listener.onJoystickEvent(jid, event == GLFW.GLFW_CONNECTED);
            }
        });
        GLFWJoystickCallback prev = GLFW.glfwSetJoystickCallback(joystickCallback);
        if (prev != null && prev.address() != joystickCallback.address()) {
            prev.free();
        }
    }

    @Override
    public RawPollData poll(int preferredJoystickId) {
        int jid = selectActiveJoystick(preferredJoystickId);
        if (jid < 0) {
            return null;
        }

        if (GLFW.glfwJoystickIsGamepad(jid) && gamepadState != null && GLFW.glfwGetGamepadState(jid, gamepadState)) {
            String name = GLFW.glfwGetGamepadName(jid);
            if (name == null || name.isBlank()) {
                name = GLFW.glfwGetJoystickName(jid);
            }
            if (name == null || name.isBlank()) {
                name = "Gamepad #" + (jid + 1);
            }

            return new RawPollData(
                    jid,
                    name,
                    true,
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_X),
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_Y),
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_X),
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_Y),
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER),
                    gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER),
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_A) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_UP) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_DOWN) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_THUMB) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_LEFT_BUMPER) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_BACK) == GLFW.GLFW_PRESS,
                    gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_START) == GLFW.GLFW_PRESS
            );
        }

        String name = GLFW.glfwGetJoystickName(jid);
        FloatBuffer axes = GLFW.glfwGetJoystickAxes(jid);
        ByteBuffer buttons = GLFW.glfwGetJoystickButtons(jid);
        ByteBuffer hats = GLFW.glfwGetJoystickHats(jid);
        return GamepadMath.mapRawJoystick(jid, name, axes, buttons, hats);
    }

    @Override
    public void dispose() {
        try {
            GLFWJoystickCallback prev = GLFW.glfwSetJoystickCallback(null);
            if (prev != null) {
                prev.free();
            }
            if (joystickCallback != null && (prev == null || prev.address() != joystickCallback.address())) {
                joystickCallback.free();
            }
        } catch (Throwable t) {
            log.debug("Ignoring GLFW joystick callback cleanup error during shutdown: {}", t.getMessage());
        } finally {
            joystickCallback = null;
        }

        if (gamepadState != null) {
            gamepadState.free();
            gamepadState = null;
        }
    }

    private static int selectActiveJoystick(int preferredJoystickId) {
        if (preferredJoystickId >= GLFW.GLFW_JOYSTICK_1
                && preferredJoystickId <= GLFW.GLFW_JOYSTICK_LAST
                && GLFW.glfwJoystickPresent(preferredJoystickId)) {
            return preferredJoystickId;
        }

        int firstRawJoystick = -1;
        for (int jid = GLFW.GLFW_JOYSTICK_1; jid <= GLFW.GLFW_JOYSTICK_LAST; jid++) {
            if (GLFW.glfwJoystickPresent(jid)) {
                if (GLFW.glfwJoystickIsGamepad(jid)) {
                    return jid;
                }
                if (firstRawJoystick < 0) {
                    firstRawJoystick = jid;
                }
            }
        }
        return firstRawJoystick;
    }
}

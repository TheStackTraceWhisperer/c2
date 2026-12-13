package com.example.client.desktop.scene;

import imgui.ImGui;
import org.lwjgl.glfw.GLFW;

/**
 * Package-private GLFW and ImGui input polling helper for {@link SceneCamera}.
 */
final class SceneCameraInputHelper {

    private double lastMouseX;
    private double lastMouseY;
    private boolean mouseDragging;

    void poll(SceneCamera camera, long windowHandle, float dt) {
        if (windowHandle == 0L) {
            return;
        }
        boolean uiWantsKeyboard = isUiWantingKeyboard();
        boolean uiWantsMouse = isUiWantingMouse();

        if (!uiWantsKeyboard) {
            pollKeyboard(camera, windowHandle, dt);
        }
        pollMouseDrag(camera, windowHandle, uiWantsMouse);
    }

    private void pollKeyboard(SceneCamera camera, long windowHandle, float dt) {
        float dYaw = 0.0f;
        float dPitch = 0.0f;
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_Q) || isKeyDown(windowHandle, GLFW.GLFW_KEY_LEFT)) {
            dYaw -= SceneCamera.KEYBOARD_TURN_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_E) || isKeyDown(windowHandle, GLFW.GLFW_KEY_RIGHT)) {
            dYaw += SceneCamera.KEYBOARD_TURN_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_UP)) {
            dPitch += SceneCamera.KEYBOARD_PITCH_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_DOWN)) {
            dPitch -= SceneCamera.KEYBOARD_PITCH_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_PAGE_UP)) {
            camera.zoom(-SceneCamera.ZOOM_SPEED * dt);
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_PAGE_DOWN)) {
            camera.zoom(SceneCamera.ZOOM_SPEED * dt);
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_HOME)) {
            camera.reset();
        }
        if (dYaw != 0.0f || dPitch != 0.0f) {
            camera.rotate(dYaw, dPitch);
        }
    }

    private void pollMouseDrag(SceneCamera camera, long windowHandle, boolean uiWantsMouse) {
        boolean mouseDown = !uiWantsMouse && (
                GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
        );
        double[] xpos = new double[1];
        double[] ypos = new double[1];
        GLFW.glfwGetCursorPos(windowHandle, xpos, ypos);

        if (!mouseDown) {
            mouseDragging = false;
            return;
        }
        if (!mouseDragging) {
            mouseDragging = true;
            lastMouseX = xpos[0];
            lastMouseY = ypos[0];
            return;
        }
        double dx = xpos[0] - lastMouseX;
        double dy = ypos[0] - lastMouseY;
        if (dx != 0.0 || dy != 0.0) {
            camera.rotate((float) (dx * SceneCamera.MOUSE_SENSITIVITY), (float) (-dy * SceneCamera.MOUSE_SENSITIVITY));
        }
        lastMouseX = xpos[0];
        lastMouseY = ypos[0];
    }

    private static boolean isUiWantingKeyboard() {
        try {
            var ctx = ImGui.getCurrentContext();
            return ctx != null && ctx.isValidPtr() && ImGui.getIO().getWantCaptureKeyboard();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isUiWantingMouse() {
        try {
            var ctx = ImGui.getCurrentContext();
            return ctx != null && ctx.isValidPtr() && ImGui.getIO().getWantCaptureMouse();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isKeyDown(long windowHandle, int key) {
        return GLFW.glfwGetKey(windowHandle, key) == GLFW.GLFW_PRESS;
    }
}

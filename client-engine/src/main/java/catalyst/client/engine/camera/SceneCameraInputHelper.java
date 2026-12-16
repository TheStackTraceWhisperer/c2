package catalyst.client.engine.camera;

import imgui.ImGui;
import org.lwjgl.glfw.GLFW;

/**
 * Package-private GLFW and ImGui input polling helper populating a {@link CameraInputDelta}.
 */
final class SceneCameraInputHelper {

    static final float KEYBOARD_TURN_SPEED = 90.0f;  // degrees / sec
    static final float KEYBOARD_PITCH_SPEED = 45.0f; // degrees / sec
    static final float ZOOM_SPEED = 10.0f;           // meters / sec
    static final float MOUSE_SENSITIVITY = 0.20f;    // degrees / pixel

    private double lastMouseX;
    private double lastMouseY;
    private boolean mouseDragging;

    void poll(CameraInputDelta delta, long windowHandle, float dt) {
        delta.clear();
        if (windowHandle == 0L) {
            return;
        }
        boolean uiWantsKeyboard = isUiWantingKeyboard();
        boolean uiWantsMouse = isUiWantingMouse();

        if (!uiWantsKeyboard) {
            pollKeyboard(delta, windowHandle, dt);
        }
        pollMouseDrag(delta, windowHandle, uiWantsMouse);
    }

    private void pollKeyboard(CameraInputDelta delta, long windowHandle, float dt) {
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_Q) || isKeyDown(windowHandle, GLFW.GLFW_KEY_LEFT)) {
            delta.deltaYaw -= KEYBOARD_TURN_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_E) || isKeyDown(windowHandle, GLFW.GLFW_KEY_RIGHT)) {
            delta.deltaYaw += KEYBOARD_TURN_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_UP)) {
            delta.deltaPitch += KEYBOARD_PITCH_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_DOWN)) {
            delta.deltaPitch -= KEYBOARD_PITCH_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_PAGE_UP)) {
            delta.zoomDelta -= ZOOM_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_PAGE_DOWN)) {
            delta.zoomDelta += ZOOM_SPEED * dt;
        }
        if (isKeyDown(windowHandle, GLFW.GLFW_KEY_HOME)) {
            delta.resetRequested = true;
        }
    }

    private void pollMouseDrag(CameraInputDelta delta, long windowHandle, boolean uiWantsMouse) {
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
            delta.deltaYaw += (float) (dx * MOUSE_SENSITIVITY);
            delta.deltaPitch += (float) (-dy * MOUSE_SENSITIVITY);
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

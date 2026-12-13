package com.example.client.desktop.state;

import com.example.client.desktop.input.GamepadSnapshot;
import com.example.client.desktop.ui.DebugLogPanel;
import com.example.client.desktop.ui.EquipmentDebugPanel;
import com.example.client.desktop.ui.RenderDebugPanel;
import com.example.client.desktop.ui.map.InGameMapPanel;
import com.example.client.desktop.ui.radar.WorldRadarPanel;
import lombok.Getter;
import lombok.Setter;
import org.lwjgl.glfw.GLFW;

/**
 * Package-private collaborator managing debug/HUD hotkeys and viewport toggle flags for {@link InGameState}.
 */
@Getter
final class InGameHotkeyState {

    private boolean f1Pressed = false;
    private boolean f2Pressed = false;
    private boolean f3Pressed = false;
    private boolean f4Pressed = false;
    private boolean f5Pressed = false;
    private boolean f6Pressed = false;
    private boolean f11Pressed = false;
    private boolean f12Pressed = false;
    private boolean mKeyPressed = false;
    private boolean firstPersonKeyPressed = false;

    @Setter private boolean pendingScreenshotCapture = false;
    @Setter private boolean pendingRenderDocCapture = false;
    private boolean showVisualZone = true;
    private boolean showCharacterModels = true;
    private boolean showCollisionCylinders = false;
    private boolean wireframe = false;

    void reset() {
        f1Pressed = false;
        f2Pressed = false;
        f3Pressed = false;
        f4Pressed = false;
        f5Pressed = false;
        f6Pressed = false;
        f11Pressed = false;
        f12Pressed = false;
        mKeyPressed = false;
        firstPersonKeyPressed = false;
        pendingScreenshotCapture = false;
        pendingRenderDocCapture = false;
    }

    void poll(
            long handle,
            float dt,
            boolean windowFocused,
            boolean uiWantsKeyboard,
            boolean inputLocked,
            GamepadSnapshot gamepad,
            WorldRadarPanel radarPanel,
            InGameMapPanel inGameMapPanel,
            EquipmentDebugPanel equipmentDebugPanel,
            RenderDebugPanel renderDebugPanel
    ) {
        boolean allowKeys = handle != 0L && windowFocused && !uiWantsKeyboard;
        pollRenderToggles(handle, allowKeys, equipmentDebugPanel, renderDebugPanel);
        pollCaptureAndMap(handle, dt, allowKeys, radarPanel, inGameMapPanel);
        if (!inputLocked && windowFocused && !uiWantsKeyboard && gamepad != null && gamepad.connected()) {
            if (gamepad.toggleMapJustPressed() && inGameMapPanel != null) {
                inGameMapPanel.toggle();
            }
            if (gamepad.toggleEquipDebugJustPressed() && equipmentDebugPanel != null) {
                equipmentDebugPanel.toggle();
            }
        }
    }

    void flushHeadlessCaptures(long windowHandle, DebugLogPanel debugLog) {
        if (windowHandle != 0L) {
            return;
        }
        if (pendingRenderDocCapture) {
            pendingRenderDocCapture = false;
            InGameDebugActions.triggerRenderDocCapture(debugLog);
        }
        if (pendingScreenshotCapture) {
            pendingScreenshotCapture = false;
            debugLog.log("Screenshot skipped (headless / no OpenGL viewport)");
        }
    }

    private void pollRenderToggles(
            long handle,
            boolean allowKeys,
            EquipmentDebugPanel equipmentDebugPanel,
            RenderDebugPanel renderDebugPanel
    ) {
        boolean f1Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F1);
        if (f1Down && !f1Pressed) wireframe = !wireframe;
        f1Pressed = f1Down;

        boolean f2Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F2);
        if (f2Down && !f2Pressed) showVisualZone = !showVisualZone;
        f2Pressed = f2Down;

        boolean f3Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F3);
        if (f3Down && !f3Pressed) showCharacterModels = !showCharacterModels;
        f3Pressed = f3Down;

        boolean f4Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F4);
        if (f4Down && !f4Pressed) showCollisionCylinders = !showCollisionCylinders;
        f4Pressed = f4Down;

        boolean f5Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F5);
        if (f5Down && !f5Pressed && equipmentDebugPanel != null) equipmentDebugPanel.toggle();
        f5Pressed = f5Down;

        boolean f6Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F6);
        if (f6Down && !f6Pressed && renderDebugPanel != null) renderDebugPanel.toggle();
        f6Pressed = f6Down;
    }

    private void pollCaptureAndMap(
            long handle, float dt, boolean allowKeys,
            WorldRadarPanel radarPanel, InGameMapPanel inGameMapPanel
    ) {
        boolean f11Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F11);
        if (f11Down && !f11Pressed) pendingScreenshotCapture = true;
        f11Pressed = f11Down;

        boolean f12Down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_F12);
        if (f12Down && !f12Pressed) pendingRenderDocCapture = true;
        f12Pressed = f12Down;

        float zoomRate = 50.0f;
        if (isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_PAGE_UP)) {
            radarPanel.getConfig().zoomSmooth(-zoomRate * dt);
        }
        if (isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_PAGE_DOWN)) {
            radarPanel.getConfig().zoomSmooth(zoomRate * dt);
        }

        boolean mDown = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_M);
        if (mDown && !mKeyPressed && inGameMapPanel != null) {
            inGameMapPanel.toggle();
        }
        mKeyPressed = mDown;
    }

    boolean pollFirstPersonToggle(long handle, boolean allowKeys) {
        boolean down = isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_V)
                || isKeyDown(handle, allowKeys, GLFW.GLFW_KEY_KP_5);
        return updateFirstPersonToggle(down);
    }

    boolean updateFirstPersonToggle(boolean down) {
        boolean toggled = down && !firstPersonKeyPressed;
        firstPersonKeyPressed = down;
        return toggled;
    }

    private static boolean isKeyDown(long handle, boolean allowKeys, int key) {
        return allowKeys && GLFW.glfwGetKey(handle, key) == GLFW.GLFW_PRESS;
    }
}

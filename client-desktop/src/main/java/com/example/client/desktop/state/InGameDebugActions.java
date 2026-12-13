package com.example.client.desktop.state;

import com.example.asset.interaction.ZoneInteraction;
import com.example.asset.interaction.ZoneInteractionParser;
import com.example.client.desktop.capture.RenderDocCapture;
import com.example.client.desktop.capture.ScreenshotCapture;
import com.example.client.desktop.input.GamepadInputService;
import com.example.client.desktop.ui.DebugLogPanel;
import imgui.ImGui;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.List;

/**
 * Package-private static debug/capture/window helpers for {@link InGameState}.
 */
@Slf4j
final class InGameDebugActions {

    static void drainGamepadHotPlugEvents(GamepadInputService gamepadService, DebugLogPanel debugLog) {
        if (gamepadService == null) {
            return;
        }
        for (String event : gamepadService.drainHotPlugEvents()) {
            debugLog.log(event);
        }
    }

    static ZoneInteraction detectActiveZoneline(List<ZoneInteraction> zoneInteractions, float x, float z) {
        for (ZoneInteraction zi : zoneInteractions) {
            if (zi.isZoneLine() && zi.containsHorizontal(x, z, 3.0f)) {
                return zi;
            }
        }
        return null;
    }

    private InGameDebugActions() {
    }

    static boolean isWindowFocused(long handle) {
        return handle != 0L && GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE;
    }

    static boolean isImGuiCapturingKeyboard(long handle) {
        if (handle == 0L) {
            return false;
        }
        try {
            var imguiCtx = ImGui.getCurrentContext();
            return imguiCtx != null && imguiCtx.isValidPtr() && ImGui.getIO().getWantCaptureKeyboard();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isImGuiCapturingMouse(long handle) {
        if (handle == 0L) {
            return false;
        }
        try {
            var imguiCtx = ImGui.getCurrentContext();
            return imguiCtx != null && imguiCtx.isValidPtr() && ImGui.getIO().getWantCaptureMouse();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void captureViewportScreenshot(int currentZoneId, DebugLogPanel debugLog) {
        try {
            Path saved = ScreenshotCapture.captureActiveFramebuffer(
                    "ingame_zone" + currentZoneId + "_" + System.currentTimeMillis()
            );
            debugLog.log("Screenshot saved -> " + saved.toAbsolutePath());
        } catch (Exception e) {
            log.warn("Failed to capture viewport screenshot: {}", e.getMessage(), e);
            debugLog.log("Screenshot capture failed: " + e.getMessage());
        }
    }

    static void triggerRenderDocCapture(DebugLogPanel debugLog) {
        if (RenderDocCapture.triggerCapture()) {
            debugLog.log("RenderDoc frame capture triggered -> " + RenderDocCapture.getRenderDocDirectory().toAbsolutePath());
        } else {
            debugLog.log("RenderDoc not attached (launch under RenderDoc to capture .rdc)");
        }
    }

    static float[] resolvePreviewSpawn(byte[] targetBytes) {
        if (targetBytes == null || targetBytes.length == 0) {
            return new float[]{0f, 0f, 0f};
        }
        List<ZoneInteraction> targetInteractions = ZoneInteractionParser.parseInteractions(targetBytes);
        for (ZoneInteraction zi : targetInteractions) {
            if (zi.isZoneEntrance()) {
                return new float[]{zi.getPosition().x(), zi.getPosition().y(), zi.getPosition().z()};
            }
        }
        return new float[]{0f, 0f, 0f};
    }
}

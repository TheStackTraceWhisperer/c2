package com.example.client.desktop.engine.services.glfw;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlfwContextServiceTest {

    @Test
    @DisplayName("prefers X11 on Linux when DISPLAY is set and X11 is supported")
    void prefersX11OnLinuxWithDisplay() {
        assertEquals(
                GLFW.GLFW_PLATFORM_X11,
                GlfwContextService.resolvePreferredPlatform("Linux", ":1", null, true, true)
        );
    }

    @Test
    @DisplayName("falls back to GLFW_ANY_PLATFORM on Linux when DISPLAY is blank or null")
    void fallsBackToAnyPlatformWithoutDisplay() {
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Linux", null, null, true, true)
        );
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Linux", "   ", null, true, true)
        );
    }

    @Test
    @DisplayName("honors explicit wayland override when Wayland is supported")
    void honorsWaylandOverride() {
        assertEquals(
                GLFW.GLFW_PLATFORM_WAYLAND,
                GlfwContextService.resolvePreferredPlatform("Linux", ":1", "wayland", true, true)
        );
    }

    @Test
    @DisplayName("honors auto and any overrides")
    void honorsAutoAndAnyOverrides() {
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Linux", ":1", "auto", true, true)
        );
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Linux", ":1", "ANY", true, true)
        );
    }

    @Test
    @DisplayName("uses GLFW_ANY_PLATFORM on non-Linux operating systems")
    void usesAnyPlatformOnNonLinux() {
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Mac OS X", ":0", null, true, false)
        );
        assertEquals(
                GLFW.GLFW_ANY_PLATFORM,
                GlfwContextService.resolvePreferredPlatform("Windows 11", null, null, false, false)
        );
    }
}

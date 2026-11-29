package com.example.client.desktop.engine.services.glfw;

import com.example.client.desktop.capture.RenderDocCapture;
import com.example.client.desktop.engine.IService;
import jakarta.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;

import java.util.Locale;

@Slf4j
@Singleton
public class GlfwContextService implements IService {

    @Getter
    private boolean initialized = false;
    private GLFWErrorCallback errorCallback;

    @Override
    public int executionOrder() {
        return Integer.MIN_VALUE;
    }

    @Override
    public void start() {
        errorCallback = GLFWErrorCallback.create((error, description) ->
            log.error("[GLFW] code={} description={}", error, GLFWErrorCallback.getDescription(description)));
        errorCallback.set();

        int preferredPlatform = resolvePreferredPlatform(
                System.getProperty("os.name"),
                System.getenv("DISPLAY"),
                readPlatformOverride(),
                GLFW.glfwPlatformSupported(GLFW.GLFW_PLATFORM_X11),
                GLFW.glfwPlatformSupported(GLFW.GLFW_PLATFORM_WAYLAND)
        );
        GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, preferredPlatform);

        if (!GLFW.glfwInit()) {
            freeCallback();
            throw new IllegalStateException("Unable to initialize GLFW");
        }
        initialized = true;
        RenderDocCapture.initialize();
        log.info("GLFW initialized (platform={})", platformName(GLFW.glfwGetPlatform()));
    }

    static int resolvePreferredPlatform(
            String osName,
            String displayEnv,
            String override,
            boolean x11Supported,
            boolean waylandSupported
    ) {
        if (override != null && !override.isBlank()) {
            String normalized = override.trim().toLowerCase(Locale.ROOT);
            if ("x11".equals(normalized) && x11Supported) {
                return GLFW.GLFW_PLATFORM_X11;
            }
            if ("wayland".equals(normalized) && waylandSupported) {
                return GLFW.GLFW_PLATFORM_WAYLAND;
            }
            if ("any".equals(normalized) || "auto".equals(normalized)) {
                return GLFW.GLFW_ANY_PLATFORM;
            }
        }
        if (osName != null && osName.toLowerCase(Locale.ROOT).contains("linux")
                && displayEnv != null && !displayEnv.isBlank()
                && x11Supported) {
            return GLFW.GLFW_PLATFORM_X11;
        }
        return GLFW.GLFW_ANY_PLATFORM;
    }

    private static String readPlatformOverride() {
        String prop = System.getProperty("c2.glfw.platform");
        if (prop != null && !prop.isBlank()) {
            return prop;
        }
        return System.getenv("C2_GLFW_PLATFORM");
    }

    private static String platformName(int platform) {
        return switch (platform) {
            case GLFW.GLFW_PLATFORM_X11 -> "X11";
            case GLFW.GLFW_PLATFORM_WAYLAND -> "Wayland";
            case GLFW.GLFW_PLATFORM_WIN32 -> "Win32";
            case GLFW.GLFW_PLATFORM_COCOA -> "Cocoa";
            case GLFW.GLFW_PLATFORM_NULL -> "Null";
            default -> "0x" + Integer.toHexString(platform);
        };
    }

    @Override
    public void stop() {
        if (!initialized) return;
        GLFW.glfwTerminate();
        freeCallback();
        initialized = false;
        log.info("GLFW terminated");
    }

    private void freeCallback() {
        GLFWErrorCallback prev = GLFW.glfwSetErrorCallback(null);
        if (prev != null) prev.free();
        errorCallback = null;
    }
}

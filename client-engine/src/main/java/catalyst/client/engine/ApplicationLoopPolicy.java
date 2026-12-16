package catalyst.client.engine;

import org.lwjgl.glfw.GLFW;

public interface ApplicationLoopPolicy {
    boolean continueRunning(int frames, long windowHandle);

    static ApplicationLoopPolicy standard() {
        return (f, h) -> h != 0L && !GLFW.glfwWindowShouldClose(h);
    }
}

package catalyst.client.engine.camera;

/**
 * Package-private per-frame camera input delta populated by {@link SceneCameraInputHelper}.
 */
final class CameraInputDelta {
    float deltaYaw;
    float deltaPitch;
    float zoomDelta;
    boolean resetRequested;

    void clear() {
        deltaYaw = 0.0f;
        deltaPitch = 0.0f;
        zoomDelta = 0.0f;
        resetRequested = false;
    }
}

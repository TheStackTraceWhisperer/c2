package catalyst.client.engine.scene;

import catalyst.client.engine.environment.ZoneEnvironmentTable;
import catalyst.client.engine.environment.ZonePointLight;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.BitSet;
import java.util.List;

/**
 * Immutable per-frame rendering state computed once at the start of
 * {@link WorldScene#renderToFramebuffer(int, int, int)} and shared across all render stages.
 */
record FrameRenderContext(
        int viewportWidth,
        int viewportHeight,
        Matrix4f projectionMatrix,
        Matrix4f viewMatrix,
        float[] projectionArray,
        float[] viewArray,
        BitSet visibleZoneObjectIds,
        ZoneEnvironmentTable envTable,
        ZoneEnvironmentTable.ResolvedEnvironment zoneEnv,
        float normalizedClock,
        float wrappedMinute,
        String weatherTag,
        Vector3f cameraWorldPos,
        Vector3f shadowTarget,
        boolean shadowsActive,
        boolean ssaoActive,
        float lightningBoost,
        List<ZonePointLight> pointLights,
        float[] pointLightIntensities
) {
}

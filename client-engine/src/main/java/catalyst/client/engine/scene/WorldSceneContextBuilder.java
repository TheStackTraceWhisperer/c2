package catalyst.client.engine.scene;

import catalyst.domain.time.VanadielTime;
import catalyst.client.engine.environment.WeatherPreset;
import catalyst.client.engine.environment.ZoneEnvironmentTable;
import catalyst.client.engine.environment.ZonePointLight;
import catalyst.client.engine.render.ZoneFrustumCuller;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.BitSet;
import java.util.List;
import java.util.Locale;

/**
 * Package-private builder for immutable {@link FrameRenderContext} instances.
 */
final class WorldSceneContextBuilder {

    private WorldSceneContextBuilder() {
    }

    static FrameRenderContext build(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            int viewportWidth,
            int viewportHeight
    ) {
        int w = Math.max(1, viewportWidth);
        int h = Math.max(1, viewportHeight);
        float aspect = (float) w / (float) h;
        Matrix4f pMat = scene.getCamera().getProjectionMatrix(aspect);
        Matrix4f vMat = scene.getCamera().getViewMatrix();

        BitSet visibleZoneObjectIds = (scene.isEnableFrustumCulling() && zoneLoader.getZoneSpaceTreeRoot() != null)
                ? ZoneFrustumCuller.collectVisibleObjectIds(zoneLoader.getZoneSpaceTreeRoot(), new Matrix4f(pMat).mul(vMat))
                : null;

        float[] proj = new float[16];
        float[] view = new float[16];
        pMat.get(proj);
        vMat.get(view);

        float wrappedMinute = computeWrappedMinute(scene);
        float normalizedClock = wrappedMinute / 1440.0f;
        WeatherPreset preset = scene.getWeatherPreset();
        String weatherTag = (preset != null && preset.id() != null)
                ? preset.id().toLowerCase(Locale.ROOT)
                : "fine";

        ZoneEnvironmentTable envTable = (zoneLoader.getLoadedZone() != null)
                ? zoneLoader.getLoadedZone().environmentTable()
                : null;
        ZoneEnvironmentTable.ResolvedEnvironment zoneEnv = resolveEnvironment(envTable, weatherTag, wrappedMinute, preset);

        Vector3f cameraWorldPos = new Vector3f(scene.getCamera().getEyeX(), scene.getCamera().getEyeY(), scene.getCamera().getEyeZ());
        SceneActor localActor = scene.getLocalPlayerActor();
        Vector3f shadowTarget = (localActor != null)
                ? new Vector3f(localActor.getX(), localActor.getY(), localActor.getZ())
                : new Vector3f(cameraWorldPos);

        boolean hasChunks = !zoneLoader.getZoneRenderChunks().isEmpty();
        boolean shadowsActive = scene.isEnableShadows() && resources.getShadowRenderer() != null && hasChunks;
        boolean ssaoActive = scene.isEnableSsao() && resources.getSsaoRenderer() != null && hasChunks;

        List<ZonePointLight> pointLights = (zoneLoader.getLoadedZone() != null)
                ? zoneLoader.getLoadedZone().pointLights()
                : List.of();
        float[] pointLightIntensities = evaluatePointLightIntensities(pointLights, normalizedClock);
        float lightningBoost = computeLightningBoost(resources);

        return new FrameRenderContext(
                w, h, pMat, vMat, proj, view, visibleZoneObjectIds, envTable, zoneEnv,
                normalizedClock, wrappedMinute, weatherTag, cameraWorldPos, shadowTarget,
                shadowsActive, ssaoActive, lightningBoost, pointLights, pointLightIntensities
        );
    }

    private static float computeWrappedMinute(WorldScene scene) {
        VanadielTime vTime = scene.isManualTimeOverride()
                ? VanadielTime.ofHour(scene.getManualTimeHour())
                : VanadielTime.now();
        float minuteOfDay = vTime.getHourFraction() * 60.0f;
        return ((minuteOfDay % 1440.0f) + 1440.0f) % 1440.0f;
    }

    private static ZoneEnvironmentTable.ResolvedEnvironment resolveEnvironment(
            ZoneEnvironmentTable envTable,
            String weatherTag,
            float wrappedMinute,
            WeatherPreset preset
    ) {
        if (envTable != null && !envTable.isEmpty()) {
            return envTable.resolve(weatherTag, wrappedMinute, null)
                    .orElseGet(() -> ZoneEnvironmentTable.fromFallbackPreset(preset, wrappedMinute));
        }
        return ZoneEnvironmentTable.fromFallbackPreset(preset, wrappedMinute);
    }

    private static float[] evaluatePointLightIntensities(List<ZonePointLight> pointLights, float normalizedClock) {
        float[] intensities = new float[pointLights.size()];
        for (int i = 0; i < pointLights.size(); i++) {
            intensities[i] = pointLights.get(i).evaluateIntensity(normalizedClock);
        }
        return intensities;
    }

    private static float computeLightningBoost(WorldSceneResources resources) {
        if (resources.getWeatherParticleSystem() != null && resources.getWeatherParticleSystem().isLightningActive()) {
            return resources.getWeatherParticleSystem().getLightningIntensity();
        }
        return 0.0f;
    }
}

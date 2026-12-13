package com.example.client.desktop.scene;

import com.example.asset.config.FfxiPathConfig;
import com.example.client.desktop.renderer.CollisionMeshRenderer;
import com.example.client.desktop.renderer.ZoneLineRenderer;
import com.ffxi.io.FileTableManager;
import com.ffxi.viewer.environment.AuthenticSkyDome;
import com.ffxi.viewer.environment.WeatherParticleSystem;
import com.ffxi.viewer.environment.WeatherPreset;
import com.ffxi.viewer.renderer.CharacterShader;
import com.ffxi.viewer.renderer.FontMojiGlRenderer;
import com.ffxi.viewer.renderer.FontMojiRenderer;
import com.ffxi.viewer.renderer.RetailActorShadowRenderer;
import com.ffxi.viewer.renderer.ZoneShader;
import com.ffxi.viewer.shader.ShadowMapRenderer;
import com.ffxi.viewer.shader.SsaoRenderer;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private GPU shader and atmospheric resource holder for {@link WorldScene}.
 */
@Slf4j
@Getter
final class WorldSceneResources {

    private ZoneShader zoneShader;
    private CharacterShader characterShader;
    private CollisionMeshRenderer collisionRenderer;
    private ZoneLineRenderer zoneLineRenderer;
    private ShadowMapRenderer shadowRenderer;
    private SsaoRenderer ssaoRenderer;
    private RetailActorShadowRenderer actorShadowRenderer;
    private AuthenticSkyDome skyDome;
    private WeatherParticleSystem weatherParticleSystem;
    private FontMojiGlRenderer fontMojiGlRenderer;
    @Setter private FileTableManager fileTableManager;

    private WeatherPreset lastSkyDomePreset;
    @Setter private float lastSkyUpdateMinute = Float.NaN;
    @Setter private String lastSkyWeatherTag = "";
    @Setter private int lastSkyZoneId = -1;
    private boolean initialized;

    void init(WeatherPreset weatherPreset) {
        if (initialized) {
            return;
        }
        try {
            this.zoneShader = new ZoneShader();
            this.characterShader = new CharacterShader();
            this.collisionRenderer = new CollisionMeshRenderer();
            this.collisionRenderer.init();
            this.zoneLineRenderer = initZoneLineRenderer();
            initShadowsAndSsao();
            this.actorShadowRenderer = initActorShadowRenderer();
            initAtmospherics(weatherPreset);
            this.fontMojiGlRenderer = initFontMojiRenderer();
            this.initialized = true;
            log.info("Initialized production WorldScene rendering pipeline");
        } catch (Exception e) {
            log.error("Failed to initialize WorldScene rendering pipeline", e);
        }
    }

    void updateSkyPreset(WeatherPreset preset) {
        if (skyDome != null && preset != null && preset != lastSkyDomePreset) {
            skyDome.updateMesh(preset);
            lastSkyDomePreset = preset;
        }
    }

    void resetSkyTracking() {
        this.lastSkyZoneId = -1;
        this.lastSkyWeatherTag = "";
        this.lastSkyUpdateMinute = Float.NaN;
    }

    void markSkyUpdated(int zoneId, String weatherTag, WeatherPreset preset, float wrappedMinute) {
        this.lastSkyZoneId = zoneId;
        this.lastSkyWeatherTag = weatherTag;
        this.lastSkyDomePreset = preset;
        this.lastSkyUpdateMinute = wrappedMinute;
    }

    void dispose() {
        closeQuietly(zoneShader);
        closeQuietly(characterShader);
        closeQuietly(actorShadowRenderer);
        closeQuietly(collisionRenderer);
        closeQuietly(zoneLineRenderer);
        closeQuietly(shadowRenderer);
        closeQuietly(ssaoRenderer);
        closeQuietly(skyDome);
        closeQuietly(weatherParticleSystem);
        closeQuietly(fontMojiGlRenderer);
        zoneShader = null;
        characterShader = null;
        actorShadowRenderer = null;
        collisionRenderer = null;
        zoneLineRenderer = null;
        shadowRenderer = null;
        ssaoRenderer = null;
        skyDome = null;
        weatherParticleSystem = null;
        fontMojiGlRenderer = null;
        lastSkyDomePreset = null;
        resetSkyTracking();
        initialized = false;
    }

    private ZoneLineRenderer initZoneLineRenderer() {
        try {
            ZoneLineRenderer renderer = new ZoneLineRenderer();
            renderer.init();
            return renderer;
        } catch (Exception e) {
            log.warn("ZoneLineRenderer unavailable in current GL context: {}", e.getMessage());
            return null;
        }
    }

    private void initShadowsAndSsao() {
        try {
            this.shadowRenderer = new ShadowMapRenderer();
            this.ssaoRenderer = new SsaoRenderer(1280, 720);
        } catch (Exception e) {
            log.warn("Shadow/SSAO systems unavailable in current GL context: {}", e.getMessage());
        }
    }

    private RetailActorShadowRenderer initActorShadowRenderer() {
        try {
            return new RetailActorShadowRenderer(FfxiPathConfig.resolveFfxiInstallDirectory(), fileTableManager);
        } catch (Exception e) {
            log.warn("RetailActorShadowRenderer unavailable in current GL context: {}", e.getMessage());
            return null;
        }
    }

    private void initAtmospherics(WeatherPreset weatherPreset) {
        try {
            this.skyDome = new AuthenticSkyDome();
            if (weatherPreset != null) {
                this.skyDome.updateMesh(weatherPreset);
                this.lastSkyDomePreset = weatherPreset;
            }
            this.weatherParticleSystem = new WeatherParticleSystem();
        } catch (Exception e) {
            log.warn("Atmospheric systems unavailable in current GL context: {}", e.getMessage());
        }
    }

    private FontMojiGlRenderer initFontMojiRenderer() {
        try {
            FontMojiRenderer mojiFont = FontMojiRenderer.load(FfxiPathConfig.resolveFfxiInstallDirectory());
            FontMojiGlRenderer renderer = new FontMojiGlRenderer(mojiFont);
            log.info("Initialized FontMojiGlRenderer from retail ROM/0/1.DAT ({}x{})",
                    mojiFont.getTexWidth(), mojiFont.getTexHeight());
            return renderer;
        } catch (Exception e) {
            log.warn("FontMojiGlRenderer unavailable (falling back to ImGui labels): {}", e.getMessage());
            return null;
        }
    }

    static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
        }
    }
}

package com.example.client.desktop.scene;

import com.ffxi.viewer.environment.ZoneEnvironmentTable;
import com.ffxi.viewer.renderer.ZoneFrustumCuller;
import com.ffxi.viewer.renderer.ZoneRenderChunk;
import com.ffxi.viewer.renderer.ZoneShader;
import com.ffxi.viewer.shader.ShadowMapRenderer;
import com.ffxi.viewer.shader.SsaoRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.util.List;

/**
 * Package-private zone shadow, SSAO, and opaque/blended geometry pass renderer.
 */
final class WorldSceneGeometryRenderer {

    private final WorldSceneLighting lighting;
    private final WorldSceneEffectRenderer effectRenderer = new WorldSceneEffectRenderer();

    WorldSceneGeometryRenderer(WorldSceneLighting lighting) {
        this.lighting = lighting;
    }

    void renderDirectionalShadowPass(
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            FrameRenderContext ctx
    ) {
        if (!ctx.shadowsActive()) {
            return;
        }
        ShadowMapRenderer shadowRenderer = resources.getShadowRenderer();
        ZoneEnvironmentTable.ResolvedEnvironment zoneEnv = ctx.zoneEnv();
        Vector3f activeDir = (zoneEnv.bgLight0Color().lengthSquared() >= zoneEnv.bgLight1Color().lengthSquared())
                ? zoneEnv.bgLight0Dir()
                : zoneEnv.bgLight1Dir();
        shadowRenderer.computeLightSpaceMatrix(activeDir, ctx.shadowTarget(), 60.0f, 10.0f, 150.0f);
        shadowRenderer.beginShadowPass();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        for (PreparedZoneChunk prepared : zoneLoader.getOpaqueChunks()) {
            ZoneRenderChunk chunk = prepared.chunk();
            if (zoneLoader.getZoneTextureLoader() != null) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, prepared.textureId());
            }
            shadowRenderer.setModelMatrix(chunk.modelMatrix(), chunk.discardThreshold());
            chunk.buffer().drawBound();
        }
        GL30.glBindVertexArray(0);
        shadowRenderer.endShadowPass(ctx.viewportWidth(), ctx.viewportHeight());
    }

    void renderSsaoPass(
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            FrameRenderContext ctx
    ) {
        if (!ctx.ssaoActive()) {
            return;
        }
        SsaoRenderer ssaoRenderer = resources.getSsaoRenderer();
        ssaoRenderer.resize(ctx.viewportWidth(), ctx.viewportHeight());
        ssaoRenderer.beginGeometryPass(ctx.projectionMatrix(), ctx.viewMatrix());
        int cullState = -1;
        for (PreparedZoneChunk prepared : zoneLoader.getOpaqueChunks()) {
            ZoneRenderChunk chunk = prepared.chunk();
            if (!ZoneFrustumCuller.isChunkVisible(chunk.zoneObjectIndex(), zoneLoader.getIndexedZoneObjectIds(), ctx.visibleZoneObjectIds())) {
                continue;
            }
            cullState = applyChunkCullState(chunk, prepared.negativeDeterminant(), cullState);
            ssaoRenderer.setGeometryModelMatrix(chunk.modelMatrix());
            chunk.buffer().drawBound();
        }
        GL30.glBindVertexArray(0);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glFrontFace(GL11.GL_CCW);
        ssaoRenderer.computeSsao(ctx.projectionMatrix(), 3.5f, 0.025f, 1.6f, true);
    }

    int[] renderZoneGeometryPasses(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            FrameRenderContext ctx
    ) {
        ZoneShader zoneShader = resources.getZoneShader();
        if (!(scene.isShowVisualZone() && zoneShader != null
                && zoneLoader.getZoneTextureLoader() != null && !zoneLoader.getZoneRenderChunks().isEmpty())) {
            return new int[]{0, 0};
        }

        zoneShader.bind();
        zoneShader.setViewProjection(ctx.projectionMatrix(), ctx.viewMatrix());
        Matrix4f lightSpaceMat = ctx.shadowsActive() ? resources.getShadowRenderer().getLightSpaceMatrix() : null;
        zoneShader.setCameraWorldPos(ctx.cameraWorldPos());
        lighting.bindZoneShaderEnvironment(
                zoneShader, scene.isEnableFog(), ctx.zoneEnv(), lightSpaceMat,
                ctx.shadowsActive(), ctx.ssaoActive(), ctx.lightningBoost(),
                ctx.viewportWidth(), ctx.viewportHeight()
        );
        zoneShader.resetSceneryState();
        bindShadowAndSsaoTextures(resources, ctx);

        ZonePassState passState = new ZonePassState();
        renderZoneGeometryPass(scene, zoneShader, zoneLoader, zoneLoader.getOpaqueChunks(), ctx, false, lightSpaceMat, passState);
        renderZoneGeometryPass(scene, zoneShader, zoneLoader, zoneLoader.getBlendedChunks(), ctx, true, lightSpaceMat, passState);

        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        if (passState.pointLightsActive) {
            zoneShader.clearPointLights();
        }
        if (!passState.boundEnvLink.isEmpty()) {
            lighting.bindZoneShaderEnvironment(
                    zoneShader, scene.isEnableFog(), ctx.zoneEnv(), lightSpaceMat,
                    ctx.shadowsActive(), ctx.ssaoActive(), ctx.lightningBoost(),
                    ctx.viewportWidth(), ctx.viewportHeight()
            );
        }

        int drawnChunks = passState.drawnChunks + effectRenderer.renderAmbientZoneEffects(
                zoneShader, zoneLoader.getZoneTextureLoader(), zoneLoader.getAmbientEffectChunks(),
                scene.isEnableFog(), scene.getElapsedSeconds(), ctx
        );
        GL30.glBindVertexArray(0);
        resetZoneShaderPassState(scene.isEnableFog(), zoneShader, ctx);
        return new int[]{drawnChunks, passState.culledChunks};
    }

    private void renderZoneGeometryPass(
            WorldScene scene,
            ZoneShader zoneShader,
            WorldSceneZoneLoader zoneLoader,
            List<PreparedZoneChunk> chunks,
            FrameRenderContext ctx,
            boolean blendedPass,
            Matrix4f lightSpaceMat,
            ZonePassState passState
    ) {
        configureZonePassBlend(zoneShader, blendedPass);
        for (PreparedZoneChunk prepared : chunks) {
            ZoneRenderChunk chunk = prepared.chunk();
            if (!ZoneFrustumCuller.isChunkVisible(chunk.zoneObjectIndex(), zoneLoader.getIndexedZoneObjectIds(), ctx.visibleZoneObjectIds())) {
                passState.culledChunks++;
                continue;
            }
            passState.drawnChunks++;
            updateChunkEnvLink(scene.isEnableFog(), zoneShader, ctx, lightSpaceMat, passState, chunk.environmentLink());
            if (chunk.hasPointLights()) {
                passState.pointLightsActive = lighting.uploadChunkPointLights(
                        zoneShader, chunk, ctx.pointLights(), ctx.pointLightIntensities(), passState.pointLightsActive
                );
            } else if (passState.pointLightsActive) {
                zoneShader.clearPointLights();
                passState.pointLightsActive = false;
            }
            if (Float.compare(chunk.discardThreshold(), passState.boundDiscardThreshold) != 0) {
                zoneShader.setDiscardThreshold(chunk.discardThreshold());
                passState.boundDiscardThreshold = chunk.discardThreshold();
            }
            zoneShader.setModelMatrix(chunk.modelMatrix(), prepared.normalMatrix());
            passState.cullState = applyChunkCullState(chunk, prepared.negativeDeterminant(), passState.cullState);
            if (prepared.textureId() != passState.boundTextureId) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, prepared.textureId());
                passState.boundTextureId = prepared.textureId();
            }
            chunk.buffer().drawBound();
        }
    }

    private void updateChunkEnvLink(
            boolean enableFog,
            ZoneShader zoneShader,
            FrameRenderContext ctx,
            Matrix4f lightSpaceMat,
            ZonePassState passState,
            String envLink
    ) {
        if (envLink.equals(passState.boundEnvLink)) {
            return;
        }
        passState.boundEnvLink = envLink;
        ZoneEnvironmentTable envTable = ctx.envTable();
        ZoneEnvironmentTable.ResolvedEnvironment chunkEnv = (!envLink.isEmpty() && envTable != null && !envTable.isEmpty())
                ? envTable.resolve(ctx.weatherTag(), ctx.wrappedMinute(), envLink).orElse(ctx.zoneEnv())
                : ctx.zoneEnv();
        lighting.bindZoneShaderEnvironment(
                zoneShader, enableFog, chunkEnv, lightSpaceMat,
                ctx.shadowsActive(), ctx.ssaoActive(), ctx.lightningBoost(),
                ctx.viewportWidth(), ctx.viewportHeight()
        );
    }

    private static void bindShadowAndSsaoTextures(WorldSceneResources resources, FrameRenderContext ctx) {
        if (ctx.shadowsActive()) {
            GL13.glActiveTexture(GL13.GL_TEXTURE2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, resources.getShadowRenderer().getDepthTextureId());
        }
        if (ctx.ssaoActive()) {
            GL13.glActiveTexture(GL13.GL_TEXTURE3);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, resources.getSsaoRenderer().getFinalSsaoTextureId(true));
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static void configureZonePassBlend(ZoneShader zoneShader, boolean blendedPass) {
        zoneShader.setOpaquePass(!blendedPass);
        GL11.glDepthMask(!blendedPass);
        if (blendedPass) {
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GL11.glPolygonOffset(-1.0f, -1.0f);
        } else {
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        }
    }

    private static int applyChunkCullState(ZoneRenderChunk chunk, boolean negativeDeterminant, int currentState) {
        int desired = chunk.invertCull() ? 0 : (negativeDeterminant ? 2 : 1);
        if (desired == currentState) {
            return currentState;
        }
        if (desired == 0) {
            GL11.glDisable(GL11.GL_CULL_FACE);
        } else {
            if (currentState <= 0) {
                GL11.glEnable(GL11.GL_CULL_FACE);
            }
            GL11.glFrontFace(desired == 2 ? GL11.GL_CW : GL11.GL_CCW);
        }
        return desired;
    }

    private static void resetZoneShaderPassState(boolean enableFog, ZoneShader zoneShader, FrameRenderContext ctx) {
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glFrontFace(GL11.GL_CCW);
        zoneShader.setOpaquePass(false);
        zoneShader.resetSceneryState();
        zoneShader.setFog(enableFog, ctx.zoneEnv().fogStart(), ctx.zoneEnv().fogEnd(), ctx.zoneEnv().fogColor());
    }

    private static final class ZonePassState {
        String boundEnvLink = "";
        int boundTextureId = -1;
        float boundDiscardThreshold = Float.NaN;
        int cullState = -1;
        boolean pointLightsActive;
        int drawnChunks;
        int culledChunks;
    }
}

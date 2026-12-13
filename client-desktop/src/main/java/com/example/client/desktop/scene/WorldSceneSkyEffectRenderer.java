package com.example.client.desktop.scene;

import com.ffxi.model.ZoneEffectGeneratorResource;
import com.ffxi.viewer.environment.ZoneEnvironmentTable;
import com.ffxi.viewer.renderer.ZoneEffectParams;
import com.ffxi.viewer.renderer.ZoneRenderChunk;
import com.ffxi.viewer.renderer.ZoneShader;
import com.ffxi.viewer.renderer.ZoneTextureLoader;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import java.util.List;
import java.util.Map;

/**
 * Package-private renderer for celestial S05 weather sky layers (sun, moon, sky dome overlays).
 */
final class WorldSceneSkyEffectRenderer {

    private final Vector4f liveEffectRgba = new Vector4f();

    void renderWeatherSkyLayers(
            ZoneShader zoneShader,
            ZoneTextureLoader textureLoader,
            Map<String, List<ZoneRenderChunk>> weatherSkyRenderChunks,
            WorldSceneLighting lighting,
            boolean enableFog,
            float elapsedSeconds,
            FrameRenderContext ctx
    ) {
        if (zoneShader == null || textureLoader == null || weatherSkyRenderChunks.isEmpty()) {
            return;
        }
        List<ZoneRenderChunk> skyChunks = resolveSkyChunks(weatherSkyRenderChunks, ctx.weatherTag());
        if (skyChunks == null || skyChunks.isEmpty()) {
            return;
        }

        beginSkyLayerPass(zoneShader, lighting, enableFog, ctx);
        float elapsedFrames = elapsedSeconds * 60.0f;
        for (ZoneRenderChunk chunk : skyChunks) {
            renderSingleSkyChunk(zoneShader, textureLoader, chunk, ctx, elapsedFrames);
        }
        endSkyLayerPass(zoneShader);
    }

    private void renderSingleSkyChunk(
            ZoneShader zoneShader,
            ZoneTextureLoader textureLoader,
            ZoneRenderChunk chunk,
            FrameRenderContext ctx,
            float elapsedFrames
    ) {
        ZoneEffectParams ep = chunk.effectParams();
        ep.evaluateLiveColor(ctx.normalizedClock(), liveEffectRgba);
        if (liveEffectRgba.w <= 0.001f) {
            return;
        }
        if (ep.blendMode() == ZoneEffectParams.BlendMode.ADDITIVE
                && (liveEffectRgba.x + liveEffectRgba.y + liveEffectRgba.z) <= 0.001f) {
            return;
        }
        Matrix4f baseModel = computeSkyBaseModel(chunk.modelMatrix(), ep, ctx.zoneEnv(), ctx.cameraWorldPos());
        if (baseModel == null) {
            return;
        }

        WorldSceneEffectRenderer.configureEffectBlendState(ep);
        GL11.glDepthMask(false);
        zoneShader.setTexCoordOffset(ep.uvScrollU() * elapsedFrames, ep.uvScrollV() * elapsedFrames);
        String texName = chunk.buffer().textureName();
        boolean hasTexture = WorldSceneEffectRenderer.hasNamedTexture(texName);
        zoneShader.setEffectState(
                ep.shaderEffectMode(), hasTexture, ep.ignoreTextureAlpha(), false,
                liveEffectRgba.x, liveEffectRgba.y, liveEffectRgba.z, liveEffectRgba.w,
                0.0f, 0.0f, 0.0f, 0.0f
        );

        Matrix4f drawModel = WorldSceneEffectRenderer.resolveEffectModelMatrix(
                baseModel, ep.billboardMode(), ctx.cameraWorldPos(), ctx.viewMatrix()
        );
        zoneShader.setMatrices(ctx.projectionMatrix(), ctx.viewMatrix(), drawModel);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        if (hasTexture) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureLoader.textureId(texName));
        }
        chunk.buffer().draw();
    }

    private static Matrix4f computeSkyBaseModel(
            Matrix4f chunkModel,
            ZoneEffectParams ep,
            ZoneEnvironmentTable.ResolvedEnvironment zoneEnv,
            Vector3f cameraWorldPos
    ) {
        Matrix4f baseModel = new Matrix4f(chunkModel);
        if (ep.attachType() == ZoneEffectGeneratorResource.ATTACH_TYPE_SUN) {
            if (zoneEnv.sunTravelDir().y < -0.15f) {
                return null;
            }
            return baseModel.setTranslation(
                    cameraWorldPos.x - zoneEnv.sunTravelDir().x * 1000.0f,
                    cameraWorldPos.y - zoneEnv.sunTravelDir().y * 1000.0f,
                    cameraWorldPos.z - zoneEnv.sunTravelDir().z * 1000.0f
            );
        }
        if (ep.attachType() == ZoneEffectGeneratorResource.ATTACH_TYPE_MOON) {
            if (zoneEnv.moonTravelDir().y < -0.15f) {
                return null;
            }
            return baseModel.setTranslation(
                    cameraWorldPos.x - zoneEnv.moonTravelDir().x * 900.0f,
                    cameraWorldPos.y - zoneEnv.moonTravelDir().y * 900.0f,
                    cameraWorldPos.z - zoneEnv.moonTravelDir().z * 900.0f
            );
        }
        if (!ep.followCamera()) {
            return null;
        }
        Vector3f baseTranslation = new Vector3f();
        baseModel.getTranslation(baseTranslation);
        return baseModel.setTranslation(
                baseTranslation.x + cameraWorldPos.x,
                baseTranslation.y + cameraWorldPos.y,
                baseTranslation.z + cameraWorldPos.z
        );
    }

    private static void beginSkyLayerPass(
            ZoneShader zoneShader,
            WorldSceneLighting lighting,
            boolean enableFog,
            FrameRenderContext ctx
    ) {
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);

        zoneShader.bind();
        lighting.bindZoneShaderEnvironment(
                zoneShader, enableFog, ctx.zoneEnv(), null, false, false, 0.0f,
                ctx.viewportWidth(), ctx.viewportHeight()
        );
        zoneShader.clearPointLights();
        zoneShader.setFog(false, ctx.zoneEnv().fogStart(), ctx.zoneEnv().fogEnd(), ctx.zoneEnv().fogColor());
        zoneShader.setCameraWorldPos(ctx.cameraWorldPos());
        zoneShader.setOpaquePass(false);
        zoneShader.setDiscardThreshold(0.0f);
    }

    private static void endSkyLayerPass(ZoneShader zoneShader) {
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        zoneShader.resetSceneryState();
    }

    private static List<ZoneRenderChunk> resolveSkyChunks(
            Map<String, List<ZoneRenderChunk>> byTag,
            String weatherTag
    ) {
        List<ZoneRenderChunk> skyChunks = byTag.get(weatherTag);
        if (skyChunks == null || skyChunks.isEmpty()) {
            skyChunks = byTag.get("suny");
        }
        if (skyChunks == null || skyChunks.isEmpty()) {
            skyChunks = byTag.get("fine");
        }
        return skyChunks;
    }
}

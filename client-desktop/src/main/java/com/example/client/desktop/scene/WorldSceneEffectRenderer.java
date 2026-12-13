package com.example.client.desktop.scene;

import com.ffxi.viewer.renderer.ZoneEffectParams;
import com.ffxi.viewer.renderer.ZoneRenderChunk;
import com.ffxi.viewer.renderer.ZoneShader;
import com.ffxi.viewer.renderer.ZoneTextureLoader;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.util.List;

/**
 * Package-private renderer for ambient S05 zone effects and billboard model matrix resolution.
 */
final class WorldSceneEffectRenderer {

    private final Vector4f liveEffectRgba = new Vector4f();

    int renderAmbientZoneEffects(
            ZoneShader zoneShader,
            ZoneTextureLoader textureLoader,
            List<ZoneRenderChunk> ambientEffectChunks,
            boolean enableFog,
            float elapsedSeconds,
            FrameRenderContext ctx
    ) {
        if (ambientEffectChunks == null || ambientEffectChunks.isEmpty()) {
            return 0;
        }

        GL11.glDisable(GL11.GL_CULL_FACE);
        zoneShader.setOpaquePass(false);
        float elapsedFrames = elapsedSeconds * 60.0f;
        int count = 0;

        for (ZoneRenderChunk chunk : ambientEffectChunks) {
            if (renderSingleAmbientChunk(zoneShader, textureLoader, chunk, enableFog, elapsedFrames, ctx)) {
                count++;
            }
        }
        return count;
    }

    private boolean renderSingleAmbientChunk(
            ZoneShader zoneShader,
            ZoneTextureLoader textureLoader,
            ZoneRenderChunk chunk,
            boolean enableFog,
            float elapsedFrames,
            FrameRenderContext ctx
    ) {
        ZoneEffectParams ep = chunk.effectParams();
        ep.evaluateLiveColor(ctx.normalizedClock(), liveEffectRgba);
        if (liveEffectRgba.w <= 0.001f) {
            return false;
        }
        configureEffectBlendState(ep);
        zoneShader.setFog(enableFog && ep.fogEnabled(), ctx.zoneEnv().fogStart(), ctx.zoneEnv().fogEnd(), ctx.zoneEnv().fogColor());
        zoneShader.setTexCoordOffset(ep.uvScrollU() * elapsedFrames, ep.uvScrollV() * elapsedFrames);
        String texName = chunk.buffer().textureName();
        boolean hasTexture = hasNamedTexture(texName);
        zoneShader.setEffectState(
                ep.shaderEffectMode(), hasTexture, ep.ignoreTextureAlpha(), ep.specularEnabled(),
                liveEffectRgba.x, liveEffectRgba.y, liveEffectRgba.z, liveEffectRgba.w,
                ep.specularR(), ep.specularG(), ep.specularB(), ep.specularA()
        );
        zoneShader.setDiscardThreshold(chunk.discardThreshold());

        Matrix4f drawModel = resolveEffectModelMatrix(chunk.modelMatrix(), ep.billboardMode(), ctx.cameraWorldPos(), ctx.viewMatrix());
        zoneShader.setMatrices(ctx.projectionMatrix(), ctx.viewMatrix(), drawModel);
        if (hasTexture) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureLoader.textureId(texName));
        }
        chunk.buffer().draw();
        return true;
    }

    static Matrix4f resolveEffectModelMatrix(
            Matrix4f baseModel,
            ZoneEffectParams.BillboardMode billboardMode,
            Vector3f cameraWorldPos,
            Matrix4f vMat
    ) {
        if (billboardMode == ZoneEffectParams.BillboardMode.NONE) {
            return baseModel;
        }
        Vector3f pos = new Vector3f();
        baseModel.getTranslation(pos);
        if (billboardMode == ZoneEffectParams.BillboardMode.CAMERA) {
            return resolveCameraBillboard(baseModel, pos, cameraWorldPos);
        }
        Vector3f scl = new Vector3f();
        baseModel.getScale(scl);
        if (billboardMode == ZoneEffectParams.BillboardMode.XZ) {
            float yaw = (float) Math.atan2(cameraWorldPos.x - pos.x, cameraWorldPos.z - pos.z);
            return new Matrix4f().translate(pos).rotateY(yaw).scale(scl);
        }
        Matrix4f billRot = new Matrix4f(vMat).setTranslation(0.0f, 0.0f, 0.0f).transpose();
        return new Matrix4f().translate(pos).mul(billRot).scale(scl);
    }

    static boolean hasNamedTexture(String texName) {
        return texName != null && !texName.isBlank() && !texName.equalsIgnoreCase("none");
    }

    static void configureEffectBlendState(ZoneEffectParams ep) {
        switch (ep.blendMode()) {
            case OPAQUE -> {
                GL11.glDisable(GL11.GL_BLEND);
                GL14.glBlendEquation(GL14.GL_FUNC_ADD);
                GL11.glDepthMask(true);
            }
            case ALPHA -> configureBlend(GL14.GL_FUNC_ADD, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, ep.depthWrite());
            case ZERO_INV_SRC -> configureBlend(GL14.GL_FUNC_ADD, GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_ALPHA, ep.depthWrite());
            case ADDITIVE -> configureBlend(GL14.GL_FUNC_ADD, GL11.GL_SRC_ALPHA, GL11.GL_ONE, ep.depthWrite());
            case SUBTRACTIVE -> configureBlend(GL14.GL_FUNC_REVERSE_SUBTRACT, GL11.GL_SRC_ALPHA, GL11.GL_ONE, ep.depthWrite());
        }
    }

    private static Matrix4f resolveCameraBillboard(Matrix4f baseModel, Vector3f pos, Vector3f cameraWorldPos) {
        float dx = cameraWorldPos.x - pos.x;
        float dy = cameraWorldPos.y - pos.y;
        float dz = cameraWorldPos.z - pos.z;
        if (dx * dx + dy * dy + dz * dz <= 1e-12f) {
            return baseModel;
        }
        float lenXZ = (float) Math.hypot(dx, dz);
        float yaw = (float) -Math.atan2(dz, dx);
        float pitch = (float) Math.atan2(dy, lenXZ);
        Matrix4f local3x3 = new Matrix4f(baseModel).setTranslation(0.0f, 0.0f, 0.0f);
        return new Matrix4f().translate(pos).rotateY(yaw).rotateZ(pitch).mul(local3x3);
    }

    private static void configureBlend(int equation, int srcFactor, int dstFactor, boolean depthWrite) {
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendEquation(equation);
        GL11.glBlendFunc(srcFactor, dstFactor);
        GL11.glDepthMask(depthWrite);
    }
}

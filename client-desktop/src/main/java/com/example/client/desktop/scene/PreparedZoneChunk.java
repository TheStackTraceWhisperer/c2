package com.example.client.desktop.scene;

import com.ffxi.viewer.renderer.ZoneRenderChunk;
import org.joml.Matrix3f;

/**
 * Package-private precomputed zone chunk render metadata sorted at zone load time
 * to minimize per-frame matrix inversions, texture hash lookups, and GL state changes.
 */
record PreparedZoneChunk(
        ZoneRenderChunk chunk,
        int textureId,
        boolean negativeDeterminant,
        Matrix3f normalMatrix
) {

    private static final float SINGULAR_EPSILON = 1e-8f;

    static PreparedZoneChunk from(ZoneRenderChunk chunk, int textureId) {
        var model = chunk.modelMatrix();
        boolean negDet = model.determinant() < 0.0f;
        Matrix3f normMat = new Matrix3f();
        if (Math.abs(model.determinant3x3()) > SINGULAR_EPSILON) {
            model.normal(normMat);
            if (!isFiniteMatrix(normMat)) {
                normMat.identity();
            }
        }
        return new PreparedZoneChunk(chunk, textureId, negDet, normMat);
    }

    private static boolean isFiniteMatrix(Matrix3f m) {
        return Float.isFinite(m.m00) && Float.isFinite(m.m01) && Float.isFinite(m.m02)
                && Float.isFinite(m.m10) && Float.isFinite(m.m11) && Float.isFinite(m.m12)
                && Float.isFinite(m.m20) && Float.isFinite(m.m21) && Float.isFinite(m.m22);
    }
}

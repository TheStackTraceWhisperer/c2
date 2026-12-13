package com.ffxi.viewer.renderer;

import com.example.asset.collision.CollisionTransform;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.environment.ZonePointLight;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/**
 * Package-private retail light-direction resolver and shadow-projection extent calculator.
 */
final class RetailShadowLightResolver {

    private final Matrix4f lightRotScratch = new Matrix4f();
    private final Vector3f cornerScratch = new Vector3f();

    /** Matches {@code shadow.rs:99-142}: strongest in-range floor lamp else directional light, clamped >= 60 deg. */
    Vector3f resolveShadowLightDirection(
            float ax,
            float ay,
            float az,
            CollisionTransform floorTx,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities,
            Vector3f directionalLightDir
    ) {
        Vector3f l0 = findStrongestLampDirection(ax, ay, az, floorTx, pointLights, pointLightIntensities);
        if (l0 == null) {
            l0 = (directionalLightDir != null && directionalLightDir.lengthSquared() > 1e-6f)
                    ? new Vector3f(directionalLightDir)
                    : new Vector3f(0.0f, -1.0f, 0.0f);
        }
        return clampMinimumLightElevation(l0);
    }

    /** Matches {@code shadow.rs:144-155}: actor bounding box projected onto light view plane. */
    float computeProjectedShadowSize(
            float ax,
            float ay,
            float az,
            Vector3f lf,
            AuthenticCharacterInstance.WorldBounds b
    ) {
        lightRotScratch.setLookAt(
                ax - lf.x, ay - lf.y, az - lf.z,
                ax, ay, az,
                0.0f, -1.0f, 0.0f
        );
        float loX = Float.POSITIVE_INFINITY;
        float loY = Float.POSITIVE_INFINITY;
        float hiX = Float.NEGATIVE_INFINITY;
        float hiY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            float x = (i & 1) == 0 ? b.minX() : b.maxX();
            float y = (i & 2) == 0 ? b.minY() : b.maxY();
            float z = (i & 4) == 0 ? b.minZ() : b.maxZ();
            cornerScratch.set(x, y, z);
            lightRotScratch.transformPosition(cornerScratch);
            loX = Math.min(loX, cornerScratch.x);
            loY = Math.min(loY, cornerScratch.y);
            hiX = Math.max(hiX, cornerScratch.x);
            hiY = Math.max(hiY, cornerScratch.y);
        }
        float size = Math.max(hiX - loX, hiY - loY);
        return Float.isFinite(size) && size > 0.01f ? size : 1.0f;
    }

    private static Vector3f findStrongestLampDirection(
            float ax,
            float ay,
            float az,
            CollisionTransform floorTx,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities
    ) {
        if (floorTx == null || pointLights == null || pointLights.isEmpty()) {
            return null;
        }
        float bestWeight = 0.0f;
        Vector3f bestDir = null;
        for (int slot = 0; slot < 4; slot++) {
            int idx = floorTx.pointLightIndex(slot);
            if (idx < 0 || idx >= pointLights.size()) {
                continue;
            }
            ZonePointLight pl = pointLights.get(idx);
            float weight = computeLampWeight(ax, ay, az, pl, readIntensity(pointLightIntensities, idx));
            if (weight > bestWeight) {
                bestWeight = weight;
                bestDir = new Vector3f(pl.position().x - ax, pl.position().y - ay, pl.position().z - az);
            }
        }
        return bestDir;
    }

    private static float readIntensity(float[] pointLightIntensities, int idx) {
        if (pointLightIntensities == null || idx < 0 || idx >= pointLightIntensities.length) {
            return 0.0f;
        }
        return pointLightIntensities[idx];
    }

    private static float computeLampWeight(float ax, float ay, float az, ZonePointLight pl, float intensity) {
        float dx = pl.position().x - ax;
        float dy = pl.position().y - ay;
        float dz = pl.position().z - az;
        float d2 = dx * dx + dy * dy + dz * dz;
        if (pl.range() <= 0.0f || Math.sqrt(d2) > pl.range()) {
            return 0.0f;
        }
        float att2 = intensity > 0.0f ? (1.0f / intensity) : 1.0f;
        return 1.0f / Math.max(d2 * att2, 1e-4f);
    }

    private static Vector3f clampMinimumLightElevation(Vector3f l0) {
        if (l0.y > 0.0f) {
            l0.set(0.45f, -0.9f, 0.0f);
        }
        l0.normalize();
        float h = (float) Math.hypot(l0.x, l0.z);
        if (h <= 1e-4f) {
            l0.set(0.01f, -1.0f, 0.0f).normalize();
            return l0;
        }
        if (l0.y >= 0.0f || -Math.atan2(l0.y, h) < (Math.PI / 3.0)) {
            l0.y = (float) (-Math.sin(Math.PI / 3.0) * h);
            l0.normalize();
        }
        if (Math.abs(l0.x) < 0.01f && Math.abs(l0.z) < 0.01f) {
            l0.x = 0.01f;
            l0.normalize();
        }
        return l0;
    }
}

package com.example.client.desktop.scene;

import com.example.asset.collision.CollisionTransform;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import com.ffxi.viewer.environment.ZoneEnvironmentTable;
import com.ffxi.viewer.environment.ZonePointLight;
import com.ffxi.viewer.model.LoadedZone;
import com.ffxi.viewer.renderer.CharacterShader;
import com.ffxi.viewer.renderer.ZoneRenderChunk;
import com.ffxi.viewer.renderer.ZoneShader;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private retail S2F environment lighting, fog, and floor point-lamp helper.
 */
final class WorldSceneLighting {

    private static final float FLOOR_MOVE_THRESHOLD_SQ = 0.0025f;

    private record CachedActorFloor(float x, float y, float z, CollisionTransform transform) {
    }

    private final float[] chunkPlPosRange = new float[16];
    private final float[] chunkPlColorIntensity = new float[16];
    private final Map<SceneActor, CachedActorFloor> actorFloorCache = new IdentityHashMap<>();
    private ZoneCollisionSystem cachedCollisionSystem;

    void bindZoneShaderEnvironment(
            ZoneShader zoneShader,
            boolean enableFog,
            ZoneEnvironmentTable.ResolvedEnvironment env,
            Matrix4f lightSpaceMat,
            boolean shadowsActive,
            boolean ssaoActive,
            float lightningBoost,
            int viewportWidth,
            int viewportHeight
    ) {
        Vector3f l0Color = (lightningBoost > 0.0f)
                ? new Vector3f(env.bgLight0Color()).add(lightningBoost, lightningBoost, lightningBoost)
                : env.bgLight0Color();
        zoneShader.setRetailEnvironment(
                env.bgLight0Dir(),
                l0Color,
                env.bgLight1Dir(),
                env.bgLight1Color(),
                env.bgAmbientColor(),
                lightSpaceMat,
                shadowsActive,
                ssaoActive,
                viewportWidth,
                viewportHeight
        );
        zoneShader.setFog(enableFog, env.fogStart(), env.fogEnd(), env.fogColor());
    }

    boolean uploadChunkPointLights(
            ZoneShader zoneShader,
            ZoneRenderChunk chunk,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities,
            boolean currentlyActive
    ) {
        if (pointLights.isEmpty() || !chunk.hasPointLights()) {
            if (currentlyActive) {
                zoneShader.clearPointLights();
            }
            return false;
        }
        int plCount = 0;
        for (int slot = 0; slot < 4; slot++) {
            int plIdx = chunk.pointLightIndex(slot);
            if (plIdx < 0 || plIdx >= pointLights.size()) {
                continue;
            }
            float intensity = pointLightIntensities[plIdx];
            ZonePointLight pl = pointLights.get(plIdx);
            if (intensity <= 0.0001f || pl.range() <= 0.0f) {
                continue;
            }
            int base = plCount * 4;
            chunkPlPosRange[base] = pl.position().x;
            chunkPlPosRange[base + 1] = pl.position().y;
            chunkPlPosRange[base + 2] = pl.position().z;
            chunkPlPosRange[base + 3] = pl.range();
            chunkPlColorIntensity[base] = pl.color().x;
            chunkPlColorIntensity[base + 1] = pl.color().y;
            chunkPlColorIntensity[base + 2] = pl.color().z;
            chunkPlColorIntensity[base + 3] = intensity;
            plCount++;
        }
        if (plCount == 0) {
            if (currentlyActive) {
                zoneShader.clearPointLights();
            }
            return false;
        }
        zoneShader.setPointLights(plCount, chunkPlPosRange, chunkPlColorIntensity);
        return true;
    }

    void configureActorLighting(
            CharacterShader characterShader,
            LoadedZone loadedZone,
            boolean enableFog,
            SceneActor actor,
            FrameRenderContext ctx
    ) {
        if (loadedZone == null) {
            characterShader.bind();
            characterShader.setActorLighting(false, null, null, null, null, 0.0f, null, 0.0f);
            characterShader.setFog(false, 0.0f, 1.0f, null);
            return;
        }

        CollisionTransform floorTx = resolveActorFloorTransform(loadedZone.collisionSystem(), actor);
        ZoneEnvironmentTable.ResolvedEnvironment actorEnv = resolveActorEnv(floorTx, ctx);
        LampSelection lamp = selectBestLamp(floorTx, actor, ctx.pointLights(), ctx.pointLightIntensities());

        characterShader.bind();
        characterShader.setActorLighting(
                true,
                actorEnv.actorLightDir(),
                actorEnv.actorLightColor(),
                actorEnv.actorAmbientColor(),
                lamp.lamp() != null ? lamp.lamp().position() : null,
                lamp.lamp() != null ? lamp.lamp().range() : 0.0f,
                lamp.lamp() != null ? lamp.lamp().color() : null,
                lamp.intensity()
        );
        characterShader.setFog(enableFog, actorEnv.fogStart(), actorEnv.fogEnd(), actorEnv.fogColor());
    }

    private CollisionTransform resolveActorFloorTransform(ZoneCollisionSystem collisionSystem, SceneActor actor) {
        if (collisionSystem == null) {
            actorFloorCache.clear();
            cachedCollisionSystem = null;
            return null;
        }
        if (cachedCollisionSystem != collisionSystem) {
            actorFloorCache.clear();
            cachedCollisionSystem = collisionSystem;
        }
        float ax = actor.getX();
        float ay = actor.getY();
        float az = actor.getZ();
        CachedActorFloor cached = actorFloorCache.get(actor);
        if (cached != null) {
            float dx = ax - cached.x();
            float dy = ay - cached.y();
            float dz = az - cached.z();
            if (dx * dx + dy * dy + dz * dz <= FLOOR_MOVE_THRESHOLD_SQ) {
                return cached.transform();
            }
        }
        CollisionTransform resolved = collisionSystem.findFloorTransform(ax, ay, az);
        actorFloorCache.put(actor, new CachedActorFloor(ax, ay, az, resolved));
        return resolved;
    }

    private static ZoneEnvironmentTable.ResolvedEnvironment resolveActorEnv(
            CollisionTransform floorTx,
            FrameRenderContext ctx
    ) {
        ZoneEnvironmentTable envTable = ctx.envTable();
        if (floorTx == null || floorTx.environmentId().isEmpty() || envTable == null || envTable.isEmpty()) {
            return ctx.zoneEnv();
        }
        return envTable.resolve(ctx.weatherTag(), ctx.wrappedMinute(), floorTx.environmentId())
                .orElse(ctx.zoneEnv());
    }

    private record LampSelection(ZonePointLight lamp, float intensity) {
    }

    private static LampSelection selectBestLamp(
            CollisionTransform floorTx,
            SceneActor actor,
            List<ZonePointLight> pointLights,
            float[] intensities
    ) {
        if (floorTx == null || pointLights.isEmpty()) {
            return new LampSelection(null, 0.0f);
        }
        float bestWeight = 0.0f;
        ZonePointLight bestLamp = null;
        float bestIntensity = 0.0f;

        for (int slot = 0; slot < 4; slot++) {
            int idx = floorTx.pointLightIndex(slot);
            if (idx < 0 || idx >= pointLights.size()) {
                continue;
            }
            float intensity = intensities[idx];
            ZonePointLight pl = pointLights.get(idx);
            if (intensity <= 0.0001f || pl.range() <= 0.0f) {
                continue;
            }
            float wt = computeLampWeight(pl, intensity, actor);
            if (wt > bestWeight) {
                bestWeight = wt;
                bestLamp = pl;
                bestIntensity = intensity;
            }
        }
        return new LampSelection(bestLamp, bestIntensity);
    }

    private static float computeLampWeight(ZonePointLight pl, float intensity, SceneActor actor) {
        float dx = pl.position().x - actor.getX();
        float dy = pl.position().y - actor.getY();
        float dz = pl.position().z - actor.getZ();
        float d2 = dx * dx + dy * dy + dz * dz;
        if (Math.sqrt(d2) > pl.range()) {
            return 0.0f;
        }
        return 1.0f / Math.max(d2 * (1.0f / intensity), 1e-4f);
    }
}

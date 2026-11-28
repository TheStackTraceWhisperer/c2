package com.ffxi.viewer.model;

import com.ffxi.model.ZoneMeshChunk;
import com.ffxi.model.ZoneMeshMath;
import com.ffxi.model.ZoneMeshVertex;
import com.ffxi.model.ZoneSpacePartitionNode;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import com.ffxi.viewer.environment.ZoneEnvironmentTable;
import com.ffxi.viewer.environment.ZonePointLight;
import com.ffxi.viewer.renderer.CharacterTextureLoader;
import com.ffxi.viewer.renderer.ZoneEffectParams;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.List;
import java.util.Map;

public record LoadedZone(
        int zoneId,
        String zoneName,
        List<ZoneChunkInstance> chunkInstances,
        Map<String, CharacterTextureLoader.TextureSource> textureSources,
        ZoneCollisionSystem collisionSystem,
        ZoneSpacePartitionNode spacePartitioningTreeRoot,
        ZoneEnvironmentTable environmentTable,
        List<ZonePointLight> pointLights,
        Map<String, List<ZoneChunkInstance>> weatherSkyEffectsByTag
) {
    private static final int[] NO_POINT_LIGHTS = {-1, -1, -1, -1};

    public LoadedZone {
        zoneName = zoneName != null ? zoneName : "";
        chunkInstances = List.copyOf(chunkInstances != null ? chunkInstances : List.of());
        textureSources = Map.copyOf(textureSources != null ? textureSources : Map.of());
        pointLights = pointLights != null ? List.copyOf(pointLights) : List.of();
        weatherSkyEffectsByTag = weatherSkyEffectsByTag != null ? Map.copyOf(weatherSkyEffectsByTag) : Map.of();
    }

    public LoadedZone(
            int zoneId,
            String zoneName,
            List<ZoneChunkInstance> chunkInstances,
            Map<String, CharacterTextureLoader.TextureSource> textureSources
    ) {
        this(zoneId, zoneName, chunkInstances, textureSources, null, null, null, List.of(), Map.of());
    }

    public LoadedZone(
            int zoneId,
            String zoneName,
            List<ZoneChunkInstance> chunkInstances,
            Map<String, CharacterTextureLoader.TextureSource> textureSources,
            ZoneCollisionSystem collisionSystem
    ) {
        this(zoneId, zoneName, chunkInstances, textureSources, collisionSystem, null, null, List.of(), Map.of());
    }

    public LoadedZone(
            int zoneId,
            String zoneName,
            List<ZoneChunkInstance> chunkInstances,
            Map<String, CharacterTextureLoader.TextureSource> textureSources,
            ZoneCollisionSystem collisionSystem,
            ZoneSpacePartitionNode spacePartitioningTreeRoot
    ) {
        this(zoneId, zoneName, chunkInstances, textureSources, collisionSystem, spacePartitioningTreeRoot,
                null, List.of(), Map.of());
    }

    public record ZoneChunkInstance(
            ZoneMeshChunk chunk,
            Matrix4f modelMatrix,
            boolean invertCull,
            float discardThreshold,
            int zoneObjectIndex,
            ZoneEffectParams effectParams,
            int[] pointLightIndices,
            String environmentLink
    ) {
        public ZoneChunkInstance {
            modelMatrix = modelMatrix != null ? new Matrix4f(modelMatrix) : new Matrix4f();
            if (pointLightIndices == null) {
                pointLightIndices = NO_POINT_LIGHTS;
            } else {
                int[] copy = new int[]{-1, -1, -1, -1};
                System.arraycopy(pointLightIndices, 0, copy, 0, Math.min(4, pointLightIndices.length));
                pointLightIndices = copy;
            }
            environmentLink = environmentLink != null ? environmentLink : "";
        }

        public ZoneChunkInstance(
                ZoneMeshChunk chunk,
                Matrix4f modelMatrix,
                boolean invertCull,
                float discardThreshold
        ) {
            this(chunk, modelMatrix, invertCull, discardThreshold, -1, null, NO_POINT_LIGHTS, "");
        }

        public ZoneChunkInstance(
                ZoneMeshChunk chunk,
                Matrix4f modelMatrix,
                boolean invertCull,
                float discardThreshold,
                int zoneObjectIndex
        ) {
            this(chunk, modelMatrix, invertCull, discardThreshold, zoneObjectIndex, null, NO_POINT_LIGHTS, "");
        }

        public ZoneChunkInstance(
                ZoneMeshChunk chunk,
                Matrix4f modelMatrix,
                boolean invertCull,
                float discardThreshold,
                int zoneObjectIndex,
                ZoneEffectParams effectParams
        ) {
            this(chunk, modelMatrix, invertCull, discardThreshold, zoneObjectIndex, effectParams, NO_POINT_LIGHTS, "");
        }

        public boolean isEffect() {
            return effectParams != null;
        }
    }

    /**
     * Axis-aligned world-space bounding box of zone geometry in native FFXI coordinates.
     */
    public record WorldBounds(
            float minX, float maxX,
            float minY, float maxY,
            float minZ, float maxZ
    ) {
        public boolean isValid() {
            return Float.isFinite(minX) && Float.isFinite(maxX) && maxX >= minX
                    && Float.isFinite(minY) && Float.isFinite(maxY) && maxY >= minY
                    && Float.isFinite(minZ) && Float.isFinite(maxZ) && maxZ >= minZ;
        }

        public float centerX() {
            return (minX + maxX) * 0.5f;
        }

        public float centerY() {
            return (minY + maxY) * 0.5f;
        }

        public float centerZ() {
            return (minZ + maxZ) * 0.5f;
        }

        public float sizeX() {
            return maxX - minX;
        }

        public float sizeY() {
            return maxY - minY;
        }

        public float sizeZ() {
            return maxZ - minZ;
        }
    }

    /**
     * Computes world-space axis-aligned bounds across all valid chunks in this loaded zone.
     */
    public WorldBounds computeWorldBounds() {
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        Vector4f scratch = new Vector4f();

        for (ZoneChunkInstance inst : chunkInstances) {
            if (!ZoneMeshMath.hasValidVertices(inst.chunk())) {
                continue;
            }
            Matrix4f m = inst.modelMatrix();
            for (ZoneMeshVertex v : inst.chunk().vertices()) {
                scratch.set(
                        ZoneMeshMath.sanitizeFinite(v.px()),
                        ZoneMeshMath.sanitizeFinite(v.py()),
                        ZoneMeshMath.sanitizeFinite(v.pz()),
                        1.0f
                );
                m.transform(scratch);
                minX = Math.min(minX, scratch.x); maxX = Math.max(maxX, scratch.x);
                minY = Math.min(minY, scratch.y); maxY = Math.max(maxY, scratch.y);
                minZ = Math.min(minZ, scratch.z); maxZ = Math.max(maxZ, scratch.z);
            }
        }
        return new WorldBounds(minX, maxX, minY, maxY, minZ, maxZ);
    }
}

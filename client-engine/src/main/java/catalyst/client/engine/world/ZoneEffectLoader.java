package catalyst.client.engine.world;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.ZoneEffectGeneratorResource;
import catalyst.dat.model.ZoneMeshChunk;
import catalyst.dat.model.ZoneMeshResource;
import catalyst.client.engine.world.ZoneDatHierarchyLookup.EffeGeneratorEntry;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private S05 ambient & weather sky effect collector for {@link ZoneModelLoader}.
 */
final class ZoneEffectLoader {

    private ZoneEffectLoader() {
    }

    static int loadAmbientZoneEffects(
            DirectoryResource rootDir,
            Map<String, ZoneMeshResource> meshesByName,
            List<LoadedZone.ZoneChunkInstance> chunkInstances
    ) {
        List<EffeGeneratorEntry> generators = new ArrayList<>();
        collectEffeGenerators(rootDir, false, generators);
        int count = 0;
        for (EffeGeneratorEntry entry : generators) {
            count += appendAmbientEffect(rootDir, entry, meshesByName, chunkInstances);
        }
        return count;
    }

    private static int appendAmbientEffect(
            DirectoryResource rootDir,
            EffeGeneratorEntry entry,
            Map<String, ZoneMeshResource> meshesByName,
            List<LoadedZone.ZoneChunkInstance> chunkInstances
    ) {
        ZoneEffectGeneratorResource gen = entry.generator();
        ZoneEffectParams params = ZoneEffectParamsBuilder.buildEffectParams(entry.dir(), rootDir, gen, false);
        if (params == null) {
            return 0;
        }
        ZoneMeshResource effectMesh = ZoneDatHierarchyLookup.findEffectMeshResource(
                entry.dir(), rootDir, gen.linkedDataId(), meshesByName);
        if (effectMesh == null || effectMesh.meshChunks().isEmpty()) {
            return 0;
        }
        Matrix4f effectMatrix = ZoneEffectParamsBuilder.buildEffectTransform(gen);
        float effDiscard = ZoneEffectParamsBuilder.computeEffectDiscard(params, effectMesh, gen);
        for (ZoneMeshChunk chunk : effectMesh.meshChunks()) {
            chunkInstances.add(new LoadedZone.ZoneChunkInstance(
                    chunk, effectMatrix, chunk.invertCull(), effDiscard, -1, params));
        }
        return effectMesh.meshChunks().size();
    }

    static Map<String, List<LoadedZone.ZoneChunkInstance>> loadWeatherSkyEffects(
            DirectoryResource rootDir,
            Map<String, ZoneMeshResource> meshesByName
    ) {
        Map<String, List<EffeGeneratorEntry>> byTag = new LinkedHashMap<>();
        collectWeatherSkyGenerators(rootDir, true, new ArrayList<>(), byTag);
        if (byTag.isEmpty()) {
            return Map.of();
        }
        Map<String, List<LoadedZone.ZoneChunkInstance>> result = new LinkedHashMap<>();
        for (var tagEntry : byTag.entrySet()) {
            List<LoadedZone.ZoneChunkInstance> tagChunks =
                    buildWeatherTagChunks(rootDir, tagEntry.getValue(), meshesByName);
            if (!tagChunks.isEmpty()) {
                result.put(tagEntry.getKey(), Collections.unmodifiableList(tagChunks));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<LoadedZone.ZoneChunkInstance> buildWeatherTagChunks(
            DirectoryResource rootDir,
            List<EffeGeneratorEntry> entries,
            Map<String, ZoneMeshResource> meshesByName
    ) {
        List<LoadedZone.ZoneChunkInstance> tagChunks = new ArrayList<>();
        for (EffeGeneratorEntry entry : entries) {
            ZoneEffectGeneratorResource gen = entry.generator();
            ZoneEffectParams params = ZoneEffectParamsBuilder.buildEffectParams(entry.dir(), rootDir, gen, true);
            if (params == null) {
                continue;
            }
            ZoneMeshResource effectMesh = ZoneDatHierarchyLookup.findEffectMeshResource(
                    entry.dir(), rootDir, gen.linkedDataId(), meshesByName);
            if (effectMesh == null || effectMesh.meshChunks().isEmpty()) {
                continue;
            }
            Matrix4f effectMatrix = ZoneEffectParamsBuilder.buildEffectTransform(gen);
            for (ZoneMeshChunk chunk : effectMesh.meshChunks()) {
                tagChunks.add(new LoadedZone.ZoneChunkInstance(
                        chunk, effectMatrix, chunk.invertCull(), 0.0f, -1, params));
            }
        }
        return tagChunks;
    }

    private static void collectEffeGenerators(DirectoryResource dir, boolean insideEffe, List<EffeGeneratorEntry> out) {
        if (dir == null) {
            return;
        }
        boolean nowInsideEffe = insideEffe
                || "effe".equalsIgnoreCase(ZoneDatHierarchyLookup.sanitizeId(dir.sectionId()));
        for (ResourceNode child : dir.children()) {
            if (nowInsideEffe && child instanceof ZoneEffectGeneratorResource gen
                    && (gen.isAmbientSingletonMesh() || gen.isStationaryLampConeMesh())) {
                out.add(new EffeGeneratorEntry(dir, gen));
            } else if (child instanceof DirectoryResource subDir) {
                collectEffeGenerators(subDir, nowInsideEffe, out);
            }
        }
    }

    private static void collectWeatherSkyGenerators(
            DirectoryResource dir,
            boolean isRootWrapper,
            List<String> stack,
            Map<String, List<EffeGeneratorEntry>> outByTag
    ) {
        if (dir == null) {
            return;
        }
        String id = ZoneDatHierarchyLookup.sanitizeId(dir.sectionId()).toLowerCase(Locale.ROOT);
        boolean pushed = !isRootWrapper && !"__root__".equals(id) && !id.isEmpty();
        if (pushed) {
            stack.add(id);
        }
        String weatherTag = resolveWeatherTag(stack);
        for (ResourceNode child : dir.children()) {
            if (weatherTag != null && child instanceof ZoneEffectGeneratorResource gen && gen.isAmbientSingletonMesh()) {
                outByTag.computeIfAbsent(weatherTag, ignored -> new ArrayList<>())
                        .add(new EffeGeneratorEntry(dir, gen));
            } else if (child instanceof DirectoryResource subDir) {
                collectWeatherSkyGenerators(subDir, false, stack, outByTag);
            }
        }
        if (pushed) {
            stack.remove(stack.size() - 1);
        }
    }

    private static String resolveWeatherTag(List<String> stack) {
        int n = stack.size();
        if (n >= 4 && "weat".equals(stack.get(2)) && !"weat".equals(stack.get(1))) {
            return null;
        }
        if (n >= 2 && "weat".equals(stack.get(n - 2))) {
            return stack.get(n - 1);
        }
        if (n >= 3 && "weat".equals(stack.get(n - 3))) {
            return stack.get(n - 2);
        }
        return null;
    }
}

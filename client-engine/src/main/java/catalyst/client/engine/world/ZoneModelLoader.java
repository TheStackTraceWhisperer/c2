package catalyst.client.engine.world;


import catalyst.dat.config.MissingAssetLogger;
import catalyst.dat.model.ZoneCollisionData;
import catalyst.dat.model.ZoneDefResource;
import catalyst.sim.ZoneCollisionSystem;
import catalyst.client.engine.render.TextureSource;
import catalyst.sim.collision.CollisionMap;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.TextureResource;
import catalyst.dat.model.ZoneMeshChunk;
import catalyst.dat.model.ZoneMeshResource;
import catalyst.dat.model.ZoneObject;
import catalyst.dat.model.ZoneSpacePartitionNode;
import catalyst.dat.parser.DatParser;
import catalyst.dat.tables.ZoneConfig;
import catalyst.dat.tables.ZoneIdToResourceId;
import catalyst.client.engine.environment.ZoneEnvironmentTable;
import catalyst.client.engine.environment.ZonePointLight;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

@Slf4j
public final class ZoneModelLoader {

    private ZoneModelLoader() {
    }

    public static LoadedZone loadZone(Path ffxiRoot, int zoneId) throws IOException {
        FileTableManager fileTableManager = ZoneSelectionCatalog.openFileTableManager(ffxiRoot, true);
        String zonePath = ZoneIdToResourceId.getMainAreaResourcePath(new ZoneConfig(zoneId), fileTableManager);
        if (zonePath == null || zonePath.isBlank()) {
            throw new IllegalStateException("Unable to resolve zone DAT path for zoneId=" + zoneId);
        }
        Path zoneDatPath = Path.of(zonePath);
        if (!Files.isRegularFile(zoneDatPath)) {
            MissingAssetLogger.logMissingPath(ffxiRoot, zoneDatPath, "zone " + zoneId);
        }

        ParsedDat zoneDat = loadDat(zoneDatPath);
        DirectoryResource rootDir = zoneDat.graph().rootDirectory();
        String zoneName = ZoneSelectionCatalog.resolveZoneName(ffxiRoot, zoneId);

        List<ZoneMeshResource> allMeshes = new ArrayList<>();
        collectZoneMeshes(rootDir, allMeshes);
        List<ZoneObject> zoneObjects = new ArrayList<>();
        collectZoneObjectsInOrder(rootDir, zoneObjects);
        Map<String, TextureSource> textureSources = new LinkedHashMap<>();
        collectTextureSources(rootDir, zoneDat.rawData(), textureSources);
        Map<String, ZoneMeshResource> meshesByName = indexMeshesByName(allMeshes);

        List<LoadedZone.ZoneChunkInstance> chunkInstances = new ArrayList<>();
        int[] sceneryCounts = ZoneSceneryLoader.appendSceneryChunks(zoneObjects, meshesByName, chunkInstances);
        ZoneEnvironmentTable environmentTable = ZoneEnvironmentTable.fromDirectory(rootDir);
        List<ZonePointLight> pointLights = ZonePointLightLoader.loadZonePointLights(rootDir);
        int effectChunks = ZoneEffectLoader.loadAmbientZoneEffects(rootDir, meshesByName, chunkInstances);
        Map<String, List<LoadedZone.ZoneChunkInstance>> skyEffects =
                ZoneEffectLoader.loadWeatherSkyEffects(rootDir, meshesByName);

        ZoneCollisionData collisionData = findZoneDefProperty(rootDir, ZoneDefResource::collisionData);
        CollisionMap collisionMap = ZoneCollisionMapMapper.toCollisionMap(collisionData);
        ZoneCollisionSystem collisionSystem = collisionMap != null ? new ZoneCollisionSystem(collisionMap) : null;
        ZoneSpacePartitionNode bspRoot = findZoneDefProperty(rootDir, ZoneDefResource::spacePartitioningTreeRoot);

        log.info(String.format(
                "[LOADER] Zone %d: %d meshes total, %d scenery objects -> %d scenery chunks, %d S05 effect chunks, %d point lights, %d weather sky tags, collision=%s",
                zoneId, allMeshes.size(), sceneryCounts[0], sceneryCounts[1], effectChunks,
                pointLights.size(), skyEffects.size(), collisionSystem != null));

        return new LoadedZone(
                zoneId, zoneName, chunkInstances, textureSources,
                collisionSystem, bspRoot, environmentTable, pointLights, skyEffects);
    }

    public static List<ZoneSelectionOption> loadZoneOptions(Path ffxiRoot) throws IOException {
        List<ZoneSelectionCatalog.ZoneOptionEntry> raw = ZoneSelectionCatalog.loadZoneOptionEntries(ffxiRoot);
        List<ZoneSelectionOption> options = new ArrayList<>(raw.size());
        for (ZoneSelectionCatalog.ZoneOptionEntry entry : raw) {
            options.add(new ZoneSelectionOption(entry.zoneId(), entry.label()));
        }
        return List.copyOf(options);
    }

    private static Map<String, ZoneMeshResource> indexMeshesByName(List<ZoneMeshResource> allMeshes) {
        Map<String, ZoneMeshResource> meshesByName = new LinkedHashMap<>();
        for (ZoneMeshResource m : allMeshes) {
            String name = sanitizeId(m.meshName()).toLowerCase(Locale.ROOT);
            if (name.isBlank()) {
                continue;
            }
            ZoneMeshResource existing = meshesByName.get(name);
            if (existing == null || (existing.meshChunks().isEmpty() && !m.meshChunks().isEmpty())) {
                meshesByName.put(name, m);
            }
        }
        return meshesByName;
    }

    private static <T> T findZoneDefProperty(DirectoryResource dir, Function<ZoneDefResource, T> extractor) {
        if (dir == null) {
            return null;
        }
        for (ResourceNode child : dir.children()) {
            if (child instanceof ZoneDefResource zoneDef) {
                T val = extractor.apply(zoneDef);
                if (val != null) {
                    return val;
                }
            } else if (child instanceof DirectoryResource subDir) {
                T nested = findZoneDefProperty(subDir, extractor);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    public static void collectZoneMeshes(ResourceNode node, List<ZoneMeshResource> meshes) {
        if (node instanceof ZoneMeshResource mesh) {
            meshes.add(mesh);
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectZoneMeshes(child, meshes);
            }
        }
    }

    public static void collectZoneObjects(ResourceNode node, Map<String, List<ZoneObject>> objectsByMeshName) {
        if (node instanceof ZoneDefResource zoneDef) {
            for (ZoneObject object : zoneDef.zoneObjects()) {
                objectsByMeshName.computeIfAbsent(sanitizeId(object.id()), ignored -> new ArrayList<>()).add(object);
            }
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectZoneObjects(child, objectsByMeshName);
            }
        }
    }

    private static void collectTextureSources(
            ResourceNode node,
            byte[] rawData,
            Map<String, TextureSource> textureSources
    ) {
        if (node instanceof TextureResource textureResource) {
            String name = TextureSource.normalizeName(textureResource.textureName());
            if (!name.isBlank()) {
                TextureSource src = new TextureSource(textureResource, rawData);
                textureSources.putIfAbsent(name, src);
                if (name.contains(" ")) {
                    textureSources.putIfAbsent(name.substring(name.lastIndexOf(' ') + 1), src);
                }
            }
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectTextureSources(child, rawData, textureSources);
            }
        }
    }

    private static void collectZoneObjectsInOrder(ResourceNode node, List<ZoneObject> zoneObjects) {
        if (node instanceof ZoneDefResource zoneDef) {
            zoneObjects.addAll(zoneDef.zoneObjects());
            return;
        }
        if (node instanceof DirectoryResource directory) {
            for (ResourceNode child : directory.children()) {
                collectZoneObjectsInOrder(child, zoneObjects);
            }
        }
    }

    public static boolean isSkyMesh(String name) {
        return ZoneSceneryLoader.isSkyMesh(name);
    }

    public static boolean isCollisionMesh(String meshName, ZoneMeshChunk chunk) {
        return ZoneSceneryLoader.isCollisionMesh(meshName, chunk);
    }

    public static ParsedDat loadDat(Path path) throws IOException {
        byte[] rawData = Files.readAllBytes(path);
        Path fileName = path.getFileName();
        String sourceName = fileName != null ? fileName.toString() : path.toString();
        return new ParsedDat(path, DatParser.parseResourceGraph(new ByteReader(rawData, sourceName)), rawData);
    }

    public static String sanitizeId(String rawId) {
        return ZoneDatHierarchyLookup.sanitizeId(rawId);
    }

    public record ZoneSelectionOption(int zoneId, String label) {
    }

    public record ParsedDat(Path path, DatResourceGraph graph, byte[] rawData) {
    }
}

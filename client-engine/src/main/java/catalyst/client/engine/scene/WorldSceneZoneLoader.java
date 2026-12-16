package catalyst.client.engine.scene;

import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.model.RawZoneInteraction;
import catalyst.dat.parser.ZoneInteractionParser;
import catalyst.sim.volume.ZoneInteraction;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.model.ZoneSpacePartitionNode;
import catalyst.dat.tables.ZoneConfig;
import catalyst.dat.tables.ZoneIdToResourceId;
import catalyst.client.engine.world.LoadedZone;
import catalyst.client.engine.world.ZoneModelLoader;
import catalyst.client.engine.render.ZoneFrustumCuller;
import catalyst.client.engine.render.ZoneMeshBuffer;
import catalyst.client.engine.render.ZoneTextureLoader;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Package-private zone geometry, texture, collision, and interaction loader for {@link WorldScene}.
 */
@Slf4j
@Getter
final class WorldSceneZoneLoader {

    private LoadedZone loadedZone;
    private ZoneTextureLoader zoneTextureLoader;
    private final List<ZoneRenderChunk> zoneRenderChunks = new ArrayList<>();
    private final List<PreparedZoneChunk> opaqueChunks = new ArrayList<>();
    private final List<PreparedZoneChunk> blendedChunks = new ArrayList<>();
    private final List<ZoneRenderChunk> ambientEffectChunks = new ArrayList<>();
    private final Map<String, List<ZoneRenderChunk>> weatherSkyRenderChunks = new HashMap<>();
    private List<ZoneInteraction> zoneInteractions = List.of();
    private ZoneSpacePartitionNode zoneSpaceTreeRoot;
    private BitSet indexedZoneObjectIds;

    void loadZone(Path ffxiRoot, int zoneId, WorldSceneResources resources) {
        this.loadedZone = null;
        this.zoneInteractions = List.of();
        this.zoneSpaceTreeRoot = null;
        this.indexedZoneObjectIds = null;
        disposeZoneRenderChunks();
        if (resources.getZoneLineRenderer() != null) {
            resources.getZoneLineRenderer().clear();
        }

        if (resources.isInitialized() && ffxiRoot != null && Files.isDirectory(ffxiRoot)) {
            loadVisualZone(ffxiRoot, zoneId, resources);
        }

        this.zoneInteractions = parseInteractions(loadZoneBytes(zoneId, resources), zoneId);
        uploadZoneLines(resources);
    }

    byte[] loadZoneBytes(int zoneId, WorldSceneResources resources) {
        byte[] tableBytes = readZoneBytesFromTables(zoneId, resources);
        if (tableBytes != null) {
            return tableBytes;
        }
        String relRom = (zoneId == 230) ? "ROM/1/31.DAT" : (zoneId == 100 ? "ROM/0/120.DAT" : null);
        if (relRom == null) {
            return null;
        }
        Optional<Path> installedPath = FfxiPathConfig.resolveRomFile(relRom);
        if (installedPath.isPresent() && Files.isRegularFile(installedPath.get())) {
            try {
                return Files.readAllBytes(installedPath.get());
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    void disposeZoneRenderChunks() {
        ambientEffectChunks.clear();
        opaqueChunks.clear();
        blendedChunks.clear();
        for (ZoneRenderChunk chunk : zoneRenderChunks) {
            WorldSceneResources.closeQuietly(chunk);
        }
        zoneRenderChunks.clear();
        for (List<ZoneRenderChunk> skyChunks : weatherSkyRenderChunks.values()) {
            for (ZoneRenderChunk chunk : skyChunks) {
                WorldSceneResources.closeQuietly(chunk);
            }
        }
        weatherSkyRenderChunks.clear();
        WorldSceneResources.closeQuietly(zoneTextureLoader);
        zoneTextureLoader = null;
    }

    void clearPartitionTree() {
        this.zoneSpaceTreeRoot = null;
        this.indexedZoneObjectIds = null;
    }

    private void loadVisualZone(Path ffxiRoot, int zoneId, WorldSceneResources resources) {
        try {
            this.loadedZone = ZoneModelLoader.loadZone(ffxiRoot, zoneId);
            this.zoneSpaceTreeRoot = loadedZone.spacePartitioningTreeRoot();
            this.indexedZoneObjectIds = ZoneFrustumCuller.collectIndexedObjectIds(zoneSpaceTreeRoot);
            this.zoneTextureLoader = new ZoneTextureLoader(loadedZone.textureSources());
            for (LoadedZone.ZoneChunkInstance inst : loadedZone.chunkInstances()) {
                ZoneRenderChunk renderChunk = toRenderChunk(inst);
                zoneRenderChunks.add(renderChunk);
                if (renderChunk.isEffect()) {
                    ambientEffectChunks.add(renderChunk);
                } else {
                    int texId = zoneTextureLoader.textureId(renderChunk.buffer().textureName());
                    PreparedZoneChunk prepared = PreparedZoneChunk.from(renderChunk, texId);
                    if (renderChunk.buffer().renderBlend()) {
                        blendedChunks.add(prepared);
                    } else {
                        opaqueChunks.add(prepared);
                    }
                }
            }
            Comparator<PreparedZoneChunk> chunkOrder = Comparator
                    .comparing((PreparedZoneChunk p) -> p.chunk().environmentLink())
                    .thenComparingInt(PreparedZoneChunk::textureId)
                    .thenComparing(p -> p.chunk().invertCull())
                    .thenComparing(PreparedZoneChunk::negativeDeterminant)
                    .thenComparingInt(p -> Float.floatToIntBits(p.chunk().discardThreshold()));
            opaqueChunks.sort(chunkOrder);
            blendedChunks.sort(chunkOrder);
            ambientEffectChunks.sort(Comparator.comparingInt(c -> c.effectParams().blendMode().subPassOrder()));
            populateWeatherSkyChunks(loadedZone.weatherSkyEffectsByTag());
            uploadCollisionMesh(resources);
            log.info("WorldScene: Loaded zone #{}: {} chunk instances, {} textures, {} point lights, {} weather sky tags",
                    zoneId, zoneRenderChunks.size(), loadedZone.textureSources().size(),
                    loadedZone.pointLights().size(), weatherSkyRenderChunks.size());
        } catch (Exception e) {
            log.error("Failed loading authentic zone #{}", zoneId, e);
            this.loadedZone = null;
            clearPartitionTree();
            disposeZoneRenderChunks();
        }
    }

    private void populateWeatherSkyChunks(Map<String, List<LoadedZone.ZoneChunkInstance>> byTag) {
        for (var entry : byTag.entrySet()) {
            List<ZoneRenderChunk> skyChunks = new ArrayList<>(entry.getValue().size());
            for (LoadedZone.ZoneChunkInstance inst : entry.getValue()) {
                skyChunks.add(toRenderChunk(inst));
            }
            weatherSkyRenderChunks.put(entry.getKey(), skyChunks);
        }
    }

    private void uploadCollisionMesh(WorldSceneResources resources) {
        if (loadedZone.collisionSystem() != null && resources.getCollisionRenderer() != null) {
            resources.getCollisionRenderer().upload(loadedZone.collisionSystem().getAllWorldTriangles());
        }
    }

    private void uploadZoneLines(WorldSceneResources resources) {
        if (resources.getZoneLineRenderer() == null || zoneInteractions.isEmpty()) {
            return;
        }
        var collisionMap = (loadedZone != null && loadedZone.collisionSystem() != null)
                ? loadedZone.collisionSystem().collisionMap()
                : null;
        resources.getZoneLineRenderer().upload(zoneInteractions, collisionMap);
    }

    private static List<ZoneInteraction> parseInteractions(byte[] zoneBytes, int zoneId) {
        if (zoneBytes == null || zoneBytes.length == 0) {
            return List.of();
        }
        try {
            List<RawZoneInteraction> rawList = ZoneInteractionParser.parseInteractions(zoneBytes);
            List<ZoneInteraction> parsed = rawList.stream()
                    .map(raw -> ZoneInteraction.ofRaw(
                            raw.posX(), raw.posY(), raw.posZ(),
                            raw.rotX(), raw.rotY(), raw.rotZ(),
                            raw.sizeX(), raw.sizeY(), raw.sizeZ(),
                            raw.sourceId(), raw.destId(),
                            raw.param(), raw.mapId(), raw.flags(),
                            raw.floor0(), raw.floor1()))
                    .toList();
            log.info("WorldScene: Parsed {} zone interactions for zone #{}", parsed.size(), zoneId);
            return parsed;
        } catch (Exception e) {
            log.warn("Failed parsing zone interactions for zone #{}: {}", zoneId, e.getMessage());
            return List.of();
        }
    }

    private static byte[] readZoneBytesFromTables(int zoneId, WorldSceneResources resources) {
        Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
        if (!Files.isDirectory(ffxiRoot)) {
            return null;
        }
        try {
            FileTableManager ftm = resources.getFileTableManager();
            if (ftm == null) {
                ftm = new FileTableManager();
                ftm.loadFromDirectory(ffxiRoot.toFile());
                resources.setFileTableManager(ftm);
            }
            String zonePath = ZoneIdToResourceId.getMainAreaResourcePath(new ZoneConfig(zoneId), ftm);
            if (zonePath != null && !zonePath.isBlank()) {
                Path p = Path.of(zonePath);
                if (Files.isRegularFile(p)) {
                    return Files.readAllBytes(p);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static ZoneRenderChunk toRenderChunk(LoadedZone.ZoneChunkInstance inst) {
        return new ZoneRenderChunk(
                new ZoneMeshBuffer(inst.chunk()),
                new Matrix4f(inst.modelMatrix()),
                inst.invertCull(),
                inst.discardThreshold(),
                inst.zoneObjectIndex(),
                inst.effectParams(),
                inst.pointLightIndices(),
                inst.environmentLink()
        );
    }
}

package catalyst.client.desktop.ui.map;

import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.config.MissingAssetLogger;
import catalyst.dat.crypto.DllLookupExtractor;
import catalyst.dat.crypto.DllLookupOffsets;
import catalyst.dat.codec.TextureDecoder;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.TextureResource;
import catalyst.dat.parser.DatParser;
import catalyst.dat.tables.ZoneMap;
import catalyst.dat.tables.ZoneMapTable;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Package-private retail {@link ZoneMapTable} loader and OpenGL map texture cache for {@link InGameMapPanel}.
 */
@Slf4j
final class ZoneMapAssetStore implements AutoCloseable {

    private ZoneMapTable zoneMapTable;
    private FileTableManager fileTableManager;
    private final Map<Long, Integer> zoneGlTextures = new HashMap<>();
    private final Map<Long, ZoneMap> zoneMapMetadata = new HashMap<>();

    static long mapKey(int zoneId, int subZoneId) {
        return (((long) zoneId) << 32) | (subZoneId & 0xFFFFFFFFL);
    }

    boolean hasLoadedTexture(int zoneId, int subZoneId) {
        return zoneGlTextures.getOrDefault(mapKey(zoneId, subZoneId), 0) > 0;
    }

    ZoneMap metadata(int zoneId, int subZoneId) {
        return zoneMapMetadata.get(mapKey(zoneId, subZoneId));
    }

    Integer textureId(int zoneId, int subZoneId) {
        return zoneGlTextures.get(mapKey(zoneId, subZoneId));
    }

    List<ZoneMap> mapsForZone(int zoneId) {
        return zoneMapTable != null ? zoneMapTable.getAllForZone(zoneId) : List.of();
    }

    void ensureLoadedAndFetchTexture(int zoneId, int subZoneId) {
        ensureTablesLoaded();
        if (zoneMapTable == null || fileTableManager == null) {
            return;
        }
        long key = mapKey(zoneId, subZoneId);
        if (zoneGlTextures.containsKey(key)) {
            return;
        }
        Optional<ZoneMap> zmOpt = zoneMapTable.get(zoneId, subZoneId);
        if (zmOpt.isEmpty()) {
            return;
        }
        ZoneMap zm = zmOpt.get();
        zoneMapMetadata.put(key, zm);
        uploadZoneMapDat(key, zoneId, subZoneId, zm);
    }

    private void ensureTablesLoaded() {
        if (zoneMapTable != null && fileTableManager != null) {
            return;
        }
        try {
            Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
            if (!Files.isDirectory(ffxiRoot)) {
                return;
            }
            Path dllPath = ffxiRoot.resolve("FFXiMain.dll");
            if (Files.exists(dllPath)) {
                byte[] dllBytes = Files.readAllBytes(dllPath);
                DllLookupOffsets offsets = DllLookupExtractor.loadFromDll(new ByteReader(dllBytes, "FFXiMain.dll"));
                if (offsets.zoneMapTableOffset() > 0) {
                    this.zoneMapTable = ZoneMapTable.load(dllBytes, offsets.zoneMapTableOffset());
                }
            }
            this.fileTableManager = new FileTableManager();
            this.fileTableManager.loadFromDirectory(ffxiRoot.toFile());
        } catch (Exception e) {
            log.warn("Failed initializing ZoneMapTable: {}", e.getMessage());
        }
    }

    private void uploadZoneMapDat(long key, int zoneId, int subZoneId, ZoneMap zm) {
        try {
            Path datPath = fileTableManager.getFileNioPath(zm.fileId());
            if (datPath == null) {
                return;
            }
            if (!Files.isRegularFile(datPath)) {
                MissingAssetLogger.logMissingPath(
                        fileTableManager.getBasePathNio(), datPath, "zoneMap " + zoneId + ":" + subZoneId);
                return;
            }
            byte[] datBytes = Files.readAllBytes(datPath);
            Path fileName = datPath.getFileName();
            String sourceName = fileName != null ? fileName.toString() : datPath.toString();
            DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(datBytes, sourceName));
            TextureResource texResource = findFirstTexture(graph.rootDirectory());
            if (texResource != null) {
                byte[] rgba = TextureDecoder.decode(datBytes, texResource);
                int texId = uploadGlTexture(rgba, texResource.width(), texResource.height());
                zoneGlTextures.put(key, texId);
                log.info("Uploaded authentic in-game map texture for zone {} subZone {}: {}x{} (GL texture #{})",
                        zoneId, subZoneId, texResource.width(), texResource.height(), texId);
            }
        } catch (Exception e) {
            log.warn("Failed loading map DAT for zone {} subZone {}: {}", zoneId, subZoneId, e.getMessage());
        }
    }

    private static TextureResource findFirstTexture(DirectoryResource dir) {
        if (dir == null) {
            return null;
        }
        for (ResourceNode child : dir.children()) {
            if (child instanceof TextureResource tr) {
                return tr;
            }
            if (child instanceof DirectoryResource subDir) {
                TextureResource nested = findFirstTexture(subDir);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static int uploadGlTexture(byte[] rgba, int width, int height) {
        int texId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

        ByteBuffer buffer = ByteBuffer.allocateDirect(rgba.length).order(ByteOrder.nativeOrder());
        buffer.put(rgba).flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, width, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return texId;
    }

    @Override
    public void close() {
        for (int texId : zoneGlTextures.values()) {
            if (texId > 0) {
                GL11.glDeleteTextures(texId);
            }
        }
        zoneGlTextures.clear();
        zoneMapMetadata.clear();
    }
}

package catalyst.server.zone.collision;

import catalyst.dat.config.FfxiPathConfig;
import catalyst.dat.config.MissingAssetLogger;
import catalyst.dat.crypto.KeyTables;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileUtil;
import catalyst.server.config.ZoneServerProperties;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.tables.ZoneConfig;
import catalyst.dat.tables.ZoneIdToResourceId;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared loader for FFXI zone binary DAT payloads from retail installations or custom asset directories.
 */
@Slf4j
public final class ZoneDatLoader {

  private static final Map<Path, FileTableManager> FILE_TABLE_CACHE = new ConcurrentHashMap<>();
  private static volatile boolean keyTablesLoaded = false;

  private ZoneDatLoader() {}

  public static byte[] loadZoneDatBytes(int zoneId, ZoneServerProperties properties) {
    ensureKeyTablesLoaded(FfxiPathConfig.resolveFfxiInstallDirectory());
    byte[] indexed = tryLoadFromRetailIndex(zoneId);
    if (indexed != null) {
      return indexed;
    }
    byte[] fallback = tryLoadFromFallbackRom(zoneId);
    if (fallback != null) {
      return fallback;
    }
    return tryLoadFromConfiguredDir(zoneId, properties);
  }

  private static byte[] tryLoadFromRetailIndex(int zoneId) {
    Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
    if (ffxiRoot == null || !Files.isDirectory(ffxiRoot)) {
      return null;
    }
    FileTableManager ftm = getOrLoadFileTableManager(ffxiRoot);
    if (ftm == null) {
      return null;
    }
    try {
      String zonePath = ZoneIdToResourceId.getMainAreaResourcePath(new ZoneConfig(zoneId), ftm);
      if (zonePath == null || zonePath.isBlank()) {
        return null;
      }
      Path resolved = Path.of(zonePath);
      if (!Files.isRegularFile(resolved)) {
        MissingAssetLogger.logMissingPath(ffxiRoot, resolved, "serverZone " + zoneId);
        return null;
      }
      log.info("[ZONE-DAT] Loading zone #{} DAT from retail FFXI index: {}", zoneId, resolved.toAbsolutePath());
      return Files.readAllBytes(resolved);
    } catch (Exception e) {
      log.warn("[ZONE-DAT] Error resolving indexed DAT for zone #{}: {}", zoneId, e.getMessage());
      return null;
    }
  }

  private static byte[] tryLoadFromFallbackRom(int zoneId) {
    String relRom = (zoneId == 230) ? "ROM/1/31.DAT" : (zoneId == 100 ? "ROM/0/120.DAT" : null);
    if (relRom == null) {
      return null;
    }
    Optional<Path> installedPath = FfxiPathConfig.resolveRomFile(relRom);
    if (installedPath.isEmpty() || !Files.isRegularFile(installedPath.get())) {
      return null;
    }
    try {
      log.info("[ZONE-DAT] Loading zone #{} DAT from retail FFXI fallback: {}",
        zoneId, installedPath.get().toAbsolutePath());
      return Files.readAllBytes(installedPath.get());
    } catch (Exception e) {
      log.warn("[ZONE-DAT] Error reading installed DAT at {}", installedPath.get(), e);
      return null;
    }
  }

  private static byte[] tryLoadFromConfiguredDir(int zoneId, ZoneServerProperties properties) {
    String configuredDir = properties != null ? properties.getAssetPath() : null;
    if (configuredDir == null || configuredDir.isBlank()) {
      return null;
    }
    String filename = switch (zoneId) {
      case 230 -> "south_san_doria_230.DAT";
      case 100 -> "west_ronfaure_100.DAT";
      default -> "zone_" + zoneId + ".DAT";
    };
    for (Path candidate : List.of(Path.of(configuredDir, "zones", filename), Path.of(configuredDir, filename))) {
      if (Files.isRegularFile(candidate)) {
        try {
          log.debug("[ZONE-DAT] Reading DAT asset from {}", candidate.toAbsolutePath());
          return Files.readAllBytes(candidate);
        } catch (Exception e) {
          log.warn("[ZONE-DAT] Error reading DAT file at {}", candidate, e);
        }
      }
    }
    return null;
  }

  private static void ensureKeyTablesLoaded(Path ffxiRoot) {
    if (keyTablesLoaded || ffxiRoot == null || !Files.isDirectory(ffxiRoot)) {
      return;
    }
    Path dll = FileUtil.resolveCaseInsensitive(ffxiRoot, "FFXiMain.dll");
    if (dll == null || !Files.isRegularFile(dll)) {
      return;
    }
    try {
      KeyTables.loadFromDll(new ByteReader(Files.readAllBytes(dll), "FFXiMain.dll"));
      keyTablesLoaded = true;
    } catch (Exception e) {
      log.debug("[ZONE-DAT] Unable to load KeyTables from {}: {}", dll, e.getMessage());
    }
  }

  private static FileTableManager getOrLoadFileTableManager(Path ffxiRoot) {
    Path normalized = ffxiRoot.toAbsolutePath().normalize();
    FileTableManager cached = FILE_TABLE_CACHE.get(normalized);
    if (cached != null) {
      return cached;
    }
    synchronized (FILE_TABLE_CACHE) {
      cached = FILE_TABLE_CACHE.get(normalized);
      if (cached != null) {
        return cached;
      }
      try {
        FileTableManager ftm = new FileTableManager();
        ftm.loadFromPath(normalized);
        if (!ftm.isFullyLoaded()) {
          return null;
        }
        FILE_TABLE_CACHE.put(normalized, ftm);
        return ftm;
      } catch (Exception e) {
        log.debug("[ZONE-DAT] Unable to load FFXI VTABLE/FTABLE from {}: {}", normalized, e.getMessage());
        return null;
      }
    }
  }
}

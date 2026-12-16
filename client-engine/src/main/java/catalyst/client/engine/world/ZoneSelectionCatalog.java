package catalyst.client.engine.world;

import catalyst.dat.crypto.KeyTables;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.io.FileUtil;
import catalyst.dat.tables.ZoneConfig;
import catalyst.dat.tables.ZoneIdToResourceId;
import catalyst.dat.tables.ZoneNameTable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Package-private FFXI file-table opener, zone name resolver, and zone selection list loader
 * extracted from {@link ZoneModelLoader}.
 */
final class ZoneSelectionCatalog {

    record ZoneOptionEntry(int zoneId, String label) {
    }

    private ZoneSelectionCatalog() {
    }

    static FileTableManager openFileTableManager(Path ffxiRoot, boolean throwOnMissing) throws IOException {
        if (!Files.isDirectory(ffxiRoot)) {
            if (throwOnMissing) {
                throw new IllegalArgumentException("FFXI path does not exist: " + ffxiRoot.toAbsolutePath());
            }
            return null;
        }
        File dllFile = FileUtil.resolveCaseInsensitive(ffxiRoot.toFile(), "FFXiMain.dll");
        if (dllFile == null || !dllFile.exists()) {
            if (throwOnMissing) {
                throw new IllegalArgumentException("FFXiMain.dll not found in: " + ffxiRoot.toAbsolutePath());
            }
            return null;
        }
        KeyTables.loadFromDll(new ByteReader(Files.readAllBytes(dllFile.toPath()), dllFile.getName()));
        FileTableManager fileTableManager = new FileTableManager();
        fileTableManager.loadFromDirectory(ffxiRoot.toFile());
        return fileTableManager;
    }

    static String resolveZoneName(Path ffxiRoot, int zoneId) {
        try {
            Path zoneNamePath = ffxiRoot.resolve(ZoneNameTable.RESOURCE_PATH);
            if (Files.exists(zoneNamePath)) {
                String zoneName = ZoneNameTable.load(Files.readAllBytes(zoneNamePath)).getName(zoneId).trim();
                if (!zoneName.isBlank()) {
                    return zoneName;
                }
            }
        } catch (IOException ignored) {
            // Fall back to numeric identifier.
        }
        return "Zone " + zoneId;
    }

    static List<ZoneOptionEntry> loadZoneOptionEntries(Path ffxiRoot) throws IOException {
        FileTableManager fileTableManager = openFileTableManager(ffxiRoot, false);
        if (fileTableManager == null) {
            return List.of();
        }
        Path zoneNamePath = ffxiRoot.resolve(ZoneNameTable.RESOURCE_PATH);
        if (!Files.exists(zoneNamePath)) {
            return List.of();
        }
        ZoneNameTable zoneNames = ZoneNameTable.load(Files.readAllBytes(zoneNamePath));
        List<ZoneOptionEntry> options = new ArrayList<>();
        for (int zoneId = 0; zoneId < zoneNames.size(); zoneId++) {
            String zoneName = zoneNames.getName(zoneId).trim();
            if (zoneName.isBlank()) {
                continue;
            }
            String zonePath = ZoneIdToResourceId.getMainAreaResourcePath(new ZoneConfig(zoneId), fileTableManager);
            if (zonePath != null && !zonePath.isBlank() && Files.exists(Path.of(zonePath))) {
                options.add(new ZoneOptionEntry(zoneId, String.format(Locale.ROOT, "%03d - %s", zoneId, zoneName)));
            }
        }
        return List.copyOf(options);
    }
}

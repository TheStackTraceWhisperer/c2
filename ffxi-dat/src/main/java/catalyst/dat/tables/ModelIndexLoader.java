package catalyst.dat.tables;

import catalyst.dat.crypto.DllLookupExtractor;
import catalyst.dat.crypto.DllLookupOffsets;
import catalyst.dat.crypto.KeyTables;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.FileTableManager;
import catalyst.dat.io.FileUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/**
 * Package-private loader that initializes {@link FileTableManager}, {@link EquipmentModelTable},
 * and race skeleton indices from a retail FFXI install root.
 */
final class ModelIndexLoader {

    record LoadedIndexData(
            Path root,
            FileTableManager fileTableManager,
            EquipmentModelTable equipmentModelTable,
            int raceConfigTableOffset,
            Map<RaceGenderConfig, Integer> skeletonFileIndices
    ) {
    }

    private ModelIndexLoader() {
    }

    static LoadedIndexData load(Path normalizedRoot) throws IOException {
        if (!Files.isDirectory(normalizedRoot)) {
            throw new IllegalArgumentException("FFXI root directory does not exist: " + normalizedRoot);
        }
        Path dllPath = FileUtil.resolveCaseInsensitive(normalizedRoot, "FFXiMain.dll");
        if (dllPath == null || !Files.isRegularFile(dllPath)) {
            throw new IllegalArgumentException("FFXiMain.dll not found in: " + normalizedRoot);
        }

        byte[] dllBytes = Files.readAllBytes(dllPath);
        Path name = dllPath.getFileName();
        String dllName = name != null ? name.toString() : "FFXiMain.dll";
        ByteReader dllReader = new ByteReader(dllBytes, dllName);

        KeyTables.loadFromDll(dllReader);
        DllLookupOffsets offsets = DllLookupExtractor.loadFromDll(new ByteReader(dllBytes, dllName));

        int raceConfigOffset = offsets.raceConfigLookupTableOffset();
        if (raceConfigOffset < 0) {
            raceConfigOffset = CharacterIdToResourceId.findRaceConfigTableOffset(dllReader);
        }

        EquipmentModelTable equipmentTable = parseEquipmentTable(dllBytes, dllName, dllPath, dllReader, offsets);
        Map<RaceGenderConfig, Integer> skeletonIndices = readSkeletonIndices(dllReader, raceConfigOffset);

        FileTableManager ftm = new FileTableManager();
        ftm.loadFromPath(normalizedRoot);

        return new LoadedIndexData(normalizedRoot, ftm, equipmentTable, raceConfigOffset, skeletonIndices);
    }

    private static EquipmentModelTable parseEquipmentTable(byte[] dllBytes, String dllName, Path dllPath,
                                                             ByteReader dllReader, DllLookupOffsets offsets) {
        ByteReader tableReader = offsets.equipmentLookupTableOffset() >= 0
                ? new ByteReader(dllReader.subBuffer(offsets.equipmentLookupTableOffset(), EquipmentModelTable.TABLE_SIZE_BYTES), dllName)
                : DllLookupExtractor.extractEquipmentLookupTable(new ByteReader(dllBytes, dllName));
        if (tableReader == null) {
            throw new IllegalStateException("Failed to find equipment lookup table in DLL: " + dllPath);
        }
        return EquipmentModelTable.parseTable(tableReader);
    }

    private static Map<RaceGenderConfig, Integer> readSkeletonIndices(ByteReader dllReader, int raceConfigOffset) {
        EnumMap<RaceGenderConfig, Integer> skeletonIndices = new EnumMap<>(RaceGenderConfig.class);
        for (RaceGenderConfig config : RaceGenderConfig.values()) {
            skeletonIndices.put(config, CharacterIdToResourceId.getRaceConfigFileTableIndex(dllReader, raceConfigOffset, config));
        }
        return Map.copyOf(skeletonIndices);
    }
}

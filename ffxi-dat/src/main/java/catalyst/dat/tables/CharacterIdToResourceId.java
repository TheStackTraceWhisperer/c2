package catalyst.dat.tables;

import catalyst.dat.crypto.DllLookupExtractor;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.ByteReaderMutator;
import catalyst.dat.io.FileTableManager;

public final class CharacterIdToResourceId {
    private static final int RACE_CONFIG_LOOKUP_TABLE_OFFSET_HINT = 0xA01BA01B;

    private CharacterIdToResourceId() {
    }

    public static int findRaceConfigTableOffset(ByteReader dllReader) {
        if (dllReader == null) {
            throw new IllegalArgumentException("dllReader must not be null");
        }
        ByteReader local = new ByteReader(dllReader.getBytes(), dllReader.getResourceName());
        int offset = DllLookupExtractor.findOffset32BE(local, RACE_CONFIG_LOOKUP_TABLE_OFFSET_HINT);
        if (offset < 0) {
            throw new IllegalStateException("Failed to find raceConfig table in DLL");
        }
        return offset;
    }

    public static int getRaceConfigFileTableIndex(ByteReader dllReader, int raceConfigOffset, RaceGenderConfig config) {
        if (dllReader == null) {
            throw new IllegalArgumentException("dllReader must not be null");
        }
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        if (raceConfigOffset < 0) {
            throw new IllegalArgumentException("raceConfigOffset must be non-negative: " + raceConfigOffset);
        }
        return ByteReaderMutator.read16(dllReader, raceConfigOffset + config.index * 2);
    }

    public static int getRaceConfigFileTableIndex(ByteReader dllReader, RaceGenderConfig config) {
        int offset = findRaceConfigTableOffset(dllReader);
        return getRaceConfigFileTableIndex(dllReader, offset, config);
    }

    public static String getRaceConfigPath(RaceGenderConfig config, ByteReader dllReader, FileTableManager ftm) {
        if (config == null || dllReader == null || ftm == null) {
            return null;
        }
        int fileTableIndex = getRaceConfigFileTableIndex(dllReader, config);
        return ftm.getFilePath(fileTableIndex);
    }

    public static String getEquipmentModelPath(RaceGenderConfig config, ItemModelSlot slot, int modelId,
            ByteReader dllReader, FileTableManager ftm) {
        ByteReader equipmentTableReader = DllLookupExtractor.extractEquipmentLookupTable(dllReader);
        if (equipmentTableReader == null) {
            return null;
        }
        return EquipmentModelTable.getItemModelPath(config, slot, modelId, equipmentTableReader, ftm);
    }
}

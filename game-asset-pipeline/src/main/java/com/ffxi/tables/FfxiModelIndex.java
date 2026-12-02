package com.ffxi.tables;

import com.ffxi.crypto.DllLookupExtractor;
import com.ffxi.crypto.DllLookupOffsets;
import com.ffxi.crypto.KeyTables;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FileTableManager;
import com.ffxi.io.FileUtil;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, per-install cached model lookup index for retail FFXI DATs.
 *
 * <p>Loads {@code FFXiMain.dll}, initializes {@link KeyTables}, extracts lookup offsets, parses
 * {@link EquipmentModelTable}, caches skeleton indices from the race-config table, and loads
 * {@link FileTableManager} once per normalized FFXI install root.
 */
public final class FfxiModelIndex {
    public static final long MIN_EQUIPMENT_DAT_BYTES = 1024L;

    /**
     * Retail FTABLE offsets relative to each playable race's {@code skeletonFileIndex} containing
     * dual-slot ({@code *0}/{@code *1}) emote and action motion DATs (bow, wave, cheer, clap, dance,
     * laugh, salute, kneel, job emotes, sitchair, etc.), verified across all 8 playable races.
     */
    public static final int BATTLE_ANIMATION_FILE_OFFSET = 2600;

    public static final int[] EMOTE_ANIMATION_FILE_OFFSETS = {
            2984, 2985, 2986, 2987, 2988, 2989, 2990, 2991,
            2992, 2993, 2995, 2996, 2997,
            3001, 3002, 3003, 3004, 3005, 3006, 3007, 3008, 3009,
            3011, 3013
    };

    private static final ConcurrentHashMap<Path, FfxiModelIndex> CACHE = new ConcurrentHashMap<>();

    private record SlotKey(RaceGenderConfig race, ItemModelSlot slot) {
    }

    private final Path ffxiRoot;
    private final FileTableManager fileTableManager;
    private final EquipmentModelTable equipmentModelTable;
    private final int raceConfigTableOffset;
    private final Map<RaceGenderConfig, Integer> skeletonFileIndices;
    private final ConcurrentHashMap<SlotKey, List<Integer>> populatedModelIdsCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<RaceGenderConfig, List<String>> emoteAnimationPathsCache = new ConcurrentHashMap<>();

    private FfxiModelIndex(
            Path ffxiRoot,
            FileTableManager fileTableManager,
            EquipmentModelTable equipmentModelTable,
            int raceConfigTableOffset,
            Map<RaceGenderConfig, Integer> skeletonFileIndices
    ) {
        this.ffxiRoot = ffxiRoot;
        this.fileTableManager = fileTableManager;
        this.equipmentModelTable = equipmentModelTable;
        this.raceConfigTableOffset = raceConfigTableOffset;
        this.skeletonFileIndices = skeletonFileIndices;
    }

    /**
     * Returns the cached {@link FfxiModelIndex} for {@code ffxiRoot}, loading and initializing it on first access.
     */
    public static FfxiModelIndex getOrLoad(Path ffxiRoot) throws IOException {
        if (ffxiRoot == null) {
            throw new IllegalArgumentException("ffxiRoot must not be null");
        }
        Path normalized = ffxiRoot.toAbsolutePath().normalize();
        try {
            return CACHE.computeIfAbsent(normalized, key -> {
                try {
                    return load(key);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /**
     * Clears all cached {@link FfxiModelIndex} instances.
     */
    public static void clearCache() {
        CACHE.clear();
    }

    private static FfxiModelIndex load(Path normalizedRoot) throws IOException {
        if (!Files.isDirectory(normalizedRoot)) {
            throw new IllegalArgumentException("FFXI root directory does not exist: " + normalizedRoot);
        }

        Path dllPath = FileUtil.resolveCaseInsensitive(normalizedRoot, "FFXiMain.dll");
        if (dllPath == null || !Files.isRegularFile(dllPath)) {
            throw new IllegalArgumentException("FFXiMain.dll not found in: " + normalizedRoot);
        }

        byte[] dllBytes = Files.readAllBytes(dllPath);
        String dllName = dllPath.getFileName() != null ? dllPath.getFileName().toString() : "FFXiMain.dll";
        ByteReader dllReader = new ByteReader(dllBytes, dllName);

        KeyTables.loadFromDll(dllReader);

        DllLookupOffsets offsets = DllLookupExtractor.loadFromDll(new ByteReader(dllBytes, dllName));

        int raceConfigOffset = offsets.raceConfigLookupTableOffset();
        if (raceConfigOffset < 0) {
            raceConfigOffset = CharacterIdToResourceId.findRaceConfigTableOffset(dllReader);
        }

        ByteReader equipmentTableReader;
        if (offsets.equipmentLookupTableOffset() >= 0) {
            equipmentTableReader = new ByteReader(
                    dllReader.subBuffer(offsets.equipmentLookupTableOffset(), EquipmentModelTable.TABLE_SIZE_BYTES),
                    dllName
            );
        } else {
            equipmentTableReader = DllLookupExtractor.extractEquipmentLookupTable(new ByteReader(dllBytes, dllName));
        }
        if (equipmentTableReader == null) {
            throw new IllegalStateException("Failed to find equipment lookup table in DLL: " + dllPath);
        }

        EquipmentModelTable equipmentModelTable = EquipmentModelTable.parseTable(equipmentTableReader);

        EnumMap<RaceGenderConfig, Integer> skeletonIndices = new EnumMap<>(RaceGenderConfig.class);
        for (RaceGenderConfig config : RaceGenderConfig.values()) {
            int skeletonIndex = CharacterIdToResourceId.getRaceConfigFileTableIndex(dllReader, raceConfigOffset, config);
            skeletonIndices.put(config, skeletonIndex);
        }

        FileTableManager ftm = new FileTableManager();
        ftm.loadFromPath(normalizedRoot);

        return new FfxiModelIndex(
                normalizedRoot,
                ftm,
                equipmentModelTable,
                raceConfigOffset,
                Collections.unmodifiableMap(skeletonIndices)
        );
    }

    public Path ffxiRoot() {
        return ffxiRoot;
    }

    public FileTableManager fileTableManager() {
        return fileTableManager;
    }

    public EquipmentModelTable equipmentModelTable() {
        return equipmentModelTable;
    }

    public int raceConfigTableOffset() {
        return raceConfigTableOffset;
    }

    public int getSkeletonFileIndex(RaceGenderConfig config) {
        if (config == null) {
            return -1;
        }
        Integer index = skeletonFileIndices.get(config);
        return index != null ? index : -1;
    }

    public String getSkeletonPath(RaceGenderConfig config) {
        int index = getSkeletonFileIndex(config);
        return index >= 0 ? fileTableManager.getFilePath(index) : null;
    }

    /**
     * Returns the upper-body animation DAT path for playable races, or {@code null} for non-playable races
     * (children and chocobos carry animations directly in their skeleton DAT).
     */
    public String getUpperBodyAnimationPath(RaceGenderConfig config) {
        if (config == null || !config.isPlayableRace()) {
            return null;
        }
        int index = getSkeletonFileIndex(config);
        return index >= 0 ? fileTableManager.getFilePath(index + 1) : null;
    }

    /**
     * Returns the battle stance animation DAT path ({@code skeletonFileIndex + 2600}, containing
     * {@code btl0/1}, draw {@code in*}, sheathe {@code ot*}, and attack {@code at*}) for playable races,
     * or {@code null} if unavailable or non-playable.
     */
    public String getBattleAnimationPath(RaceGenderConfig config) {
        if (config == null || !config.isPlayableRace()) {
            return null;
        }
        int index = getSkeletonFileIndex(config);
        if (index < 0) {
            return null;
        }
        int battleIndex = index + BATTLE_ANIMATION_FILE_OFFSET;
        Path datPath = fileTableManager.getFileNioPath(battleIndex);
        if (!isValidNonDummyDat(datPath, getSkeletonPath(config), getUpperBodyAnimationPath(config))) {
            return null;
        }
        return fileTableManager.getFilePath(battleIndex);
    }

    public int getEquipmentFileIndex(RaceGenderConfig config, ItemModelSlot slot, int modelId) {
        return equipmentModelTable.getFileTableIndex(config, slot, modelId);
    }

    public String getEquipmentModelPath(RaceGenderConfig config, ItemModelSlot slot, int modelId) {
        return equipmentModelTable.getItemModelPath(config, slot, modelId, fileTableManager);
    }

    /**
     * Lazily enumerates and caches all equipment model IDs for {@code config} and {@code slot}
     * whose DAT file resolves in {@link FileTableManager}, exists on disk with size
     * {@code >= MIN_EQUIPMENT_DAT_BYTES}, and does not point to the race's skeleton or upper-body
     * animation dummy DAT.
     */
    public List<Integer> getPopulatedModelIds(RaceGenderConfig config, ItemModelSlot slot) {
        if (config == null || slot == null) {
            return List.of();
        }
        return populatedModelIdsCache.computeIfAbsent(new SlotKey(config, slot), key -> computePopulatedModelIds(key.race(), key.slot()));
    }

    private List<Integer> computePopulatedModelIds(RaceGenderConfig config, ItemModelSlot slot) {
        List<Integer> candidates = equipmentModelTable.getPopulatedModelIds(config, slot);
        if (candidates.isEmpty()) {
            return List.of();
        }
        String skeletonPath = getSkeletonPath(config);
        String upperAnimPath = getUpperBodyAnimationPath(config);

        List<Integer> valid = new ArrayList<>(candidates.size());
        for (int modelId : candidates) {
            int fileIndex = equipmentModelTable.getFileTableIndex(config, slot, modelId);
            if (fileIndex < 0) {
                continue;
            }
            Path datPath = fileTableManager.getFileNioPath(fileIndex);
            if (!isValidNonDummyDat(datPath, skeletonPath, upperAnimPath)) {
                continue;
            }
            valid.add(modelId);
        }
        return List.copyOf(valid);
    }

    /**
     * Lazily resolves and caches the retail emote / action motion DAT paths for a playable race,
     * deduplicated and filtered to existing non-dummy DAT files. Returns an empty list for
     * non-playable races or {@code null}.
     */
    public List<String> getEmoteAnimationPaths(RaceGenderConfig config) {
        if (config == null || !config.isPlayableRace()) {
            return List.of();
        }
        return emoteAnimationPathsCache.computeIfAbsent(config, this::computeEmoteAnimationPaths);
    }

    private List<String> computeEmoteAnimationPaths(RaceGenderConfig config) {
        int baseIndex = getSkeletonFileIndex(config);
        if (baseIndex < 0) {
            return List.of();
        }
        String skeletonPath = getSkeletonPath(config);
        String upperAnimPath = getUpperBodyAnimationPath(config);
        Set<String> resolvedPaths = new LinkedHashSet<>();

        for (int offset : EMOTE_ANIMATION_FILE_OFFSETS) {
            Path datPath = fileTableManager.getFileNioPath(baseIndex + offset);
            if (!isValidNonDummyDat(datPath, skeletonPath, upperAnimPath)) {
                continue;
            }
            resolvedPaths.add(datPath.toString());
        }
        return List.copyOf(resolvedPaths);
    }

    private static boolean isValidNonDummyDat(Path datPath, String skeletonPath, String upperAnimPath) {
        if (datPath == null) {
            return false;
        }
        String pathStr = datPath.toString();
        if (skeletonPath != null && pathStr.equalsIgnoreCase(skeletonPath)) {
            return false;
        }
        if (upperAnimPath != null && pathStr.equalsIgnoreCase(upperAnimPath)) {
            return false;
        }
        try {
            return Files.isRegularFile(datPath) && Files.size(datPath) >= MIN_EQUIPMENT_DAT_BYTES;
        } catch (IOException ignored) {
            return false;
        }
    }

    public int getNpcModelFileIndex(int modelId) {
        return NpcModelTable.getNpcModelFileIndex(modelId);
    }

    public String getNpcModelPath(int modelId) {
        return NpcModelTable.getNpcModelPath(modelId, fileTableManager);
    }

    public String getFilePath(int fileIndex) {
        if (fileIndex < 0) {
            return null;
        }
        return fileTableManager.getFilePath(fileIndex);
    }
}

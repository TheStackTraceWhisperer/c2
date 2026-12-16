package catalyst.dat.tables;

import catalyst.dat.io.FileTableManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, per-install cached model lookup index for retail FFXI DATs.
 *
 * <p>Loads {@code FFXiMain.dll}, initializes {@link catalyst.dat.crypto.KeyTables}, extracts lookup offsets, parses
 * {@link EquipmentModelTable}, caches skeleton indices from the race-config table, and loads
 * {@link FileTableManager} once per normalized FFXI install root.
 */
public final class FfxiModelIndex {
    public static final long MIN_EQUIPMENT_DAT_BYTES = 1024L;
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

    private FfxiModelIndex(ModelIndexLoader.LoadedIndexData data) {
        this.ffxiRoot = data.root();
        this.fileTableManager = data.fileTableManager();
        this.equipmentModelTable = data.equipmentModelTable();
        this.raceConfigTableOffset = data.raceConfigTableOffset();
        this.skeletonFileIndices = data.skeletonFileIndices();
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
                    return new FfxiModelIndex(ModelIndexLoader.load(key));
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

    public String getUpperBodyAnimationPath(RaceGenderConfig config) {
        if (config == null || !config.isPlayableRace()) {
            return null;
        }
        int index = getSkeletonFileIndex(config);
        return index >= 0 ? fileTableManager.getFilePath(index + 1) : null;
    }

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

    public List<Integer> getPopulatedModelIds(RaceGenderConfig config, ItemModelSlot slot) {
        if (config == null || slot == null) {
            return List.of();
        }
        return populatedModelIdsCache.computeIfAbsent(new SlotKey(config, slot),
                key -> computePopulatedModelIds(key.race(), key.slot()));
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
            if (fileIndex >= 0 && isValidNonDummyDat(fileTableManager.getFileNioPath(fileIndex), skeletonPath, upperAnimPath)) {
                valid.add(modelId);
            }
        }
        return List.copyOf(valid);
    }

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
            if (isValidNonDummyDat(datPath, skeletonPath, upperAnimPath)) {
                resolvedPaths.add(datPath.toString());
            }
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
        return fileIndex >= 0 ? fileTableManager.getFilePath(fileIndex) : null;
    }
}

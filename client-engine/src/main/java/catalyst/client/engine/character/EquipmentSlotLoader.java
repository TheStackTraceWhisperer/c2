package catalyst.client.engine.character;

import catalyst.client.engine.render.TextureSource;
import catalyst.domain.character.ActorAppearance;
import catalyst.dat.config.MissingAssetLogger;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.parser.ModelInfoParser;
import catalyst.dat.tables.FfxiModelIndex;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.DatResourceScanner.ParsedDat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private loader for equipped character armor, face, and weapon slots.
 */
final class EquipmentSlotLoader {

    private final FfxiModelIndex index;
    private final RaceGenderConfig race;
    private final ActorLoadState state;

    EquipmentSlotLoader(FfxiModelIndex index, RaceGenderConfig race, ActorLoadState state) {
        this.index = index;
        this.race = race;
        this.state = state;
    }

    int loadAllEquipmentSlots(ActorAppearance appearance) throws IOException {
        int bodySkirtSelector = 0;
        for (Map.Entry<ItemModelSlot, Integer> entry : buildRequestedModelIds(appearance).entrySet()) {
            int selector = loadEquipmentSlot(entry.getKey(), entry.getValue());
            if (entry.getKey() == ItemModelSlot.Body && selector > 0) {
                bodySkirtSelector = selector;
            }
        }
        return bodySkirtSelector;
    }

    private int loadEquipmentSlot(ItemModelSlot slot, int modelId) throws IOException {
        if (slot == ItemModelSlot.Face && race.isChocobo()) {
            return 0;
        }
        if (isWeaponSlot(slot) && (modelId == 0 || race.isNpcRace())) {
            if (!race.isNpcRace()) {
                state.slotLoadInfos.put(slot, new LoadedCharacter.SlotLoadInfo(modelId, 0, false, null, 0, 0));
            }
            return 0;
        }
        return loadResolvedEquipmentSlot(slot, modelId);
    }

    private int loadResolvedEquipmentSlot(ItemModelSlot slot, int modelId) throws IOException {
        boolean fallbackAllowed = isArmorOrFaceSlot(slot);
        int activeId = modelId;
        String meshPath = resolveEquipmentPath(slot, modelId, fallbackAllowed);
        if (meshPath == null) {
            recordMissingSlot(slot, modelId, fallbackAllowed);
            return 0;
        }
        if (!meshPath.equals(index.getEquipmentModelPath(race, slot, modelId)) && fallbackAllowed && modelId != 0) {
            activeId = 0;
        }

        ParsedDat equipmentDat = DatResourceScanner.loadDat(Path.of(meshPath));
        List<SkeletonMeshResource> slotMeshes = new ArrayList<>();
        DatResourceScanner.collectSkeletonMeshes(equipmentDat.graph().rootDirectory(), slotMeshes);

        if (slotMeshes.isEmpty() && fallbackAllowed && activeId != 0) {
            String fallbackPath = index.getEquipmentModelPath(race, slot, 0);
            if (!DatResourceScanner.isDummyEquipmentPath(fallbackPath, state.skeletonPath, state.upperAnimPath)) {
                equipmentDat = DatResourceScanner.loadDat(Path.of(fallbackPath));
                slotMeshes.clear();
                DatResourceScanner.collectSkeletonMeshes(equipmentDat.graph().rootDirectory(), slotMeshes);
                activeId = 0;
                meshPath = fallbackPath;
            }
        }

        if (slotMeshes.isEmpty() && isWeaponSlot(slot)) {
            state.slotLoadInfos.put(slot, new LoadedCharacter.SlotLoadInfo(modelId, 0, false, meshPath, 0, 0));
            return 0;
        }

        recordLoadedSlot(slot, modelId, activeId, meshPath, fallbackAllowed, equipmentDat, slotMeshes);
        return slot == ItemModelSlot.Body ? DatResourceScanner.parseSkirtSelector(equipmentDat.rawData()) : 0;
    }

    private void recordMissingSlot(ItemModelSlot slot, int modelId, boolean fallbackAllowed) {
        String rawPath = index.getEquipmentModelPath(race, slot, modelId);
        if (rawPath != null && !Files.isRegularFile(Path.of(rawPath))) {
            MissingAssetLogger.logMissingPath(
                    index.ffxiRoot(), Path.of(rawPath), "equipment " + race + "/" + slot + "/" + modelId);
        }
        if (isWeaponSlot(slot)) {
            state.slotLoadInfos.put(slot, new LoadedCharacter.SlotLoadInfo(modelId, 0, false, rawPath, 0, 0));
        } else {
            state.slotLoadInfos.put(slot, new LoadedCharacter.SlotLoadInfo(modelId, 0, modelId != 0 && fallbackAllowed, null, 0, 0));
        }
    }

    private String resolveEquipmentPath(ItemModelSlot slot, int modelId, boolean fallbackAllowed) {
        String meshPath = index.getEquipmentModelPath(race, slot, modelId);
        if (DatResourceScanner.isDummyEquipmentPath(meshPath, state.skeletonPath, state.upperAnimPath)) {
            if (fallbackAllowed && modelId != 0) {
                String zeroPath = index.getEquipmentModelPath(race, slot, 0);
                return DatResourceScanner.isDummyEquipmentPath(zeroPath, state.skeletonPath, state.upperAnimPath) ? null : zeroPath;
            }
            return null;
        }
        return meshPath;
    }

    private void recordLoadedSlot(
            ItemModelSlot slot,
            int requestedId,
            int activeId,
            String resolvedDatPath,
            boolean fallbackAllowed,
            ParsedDat equipmentDat,
            List<SkeletonMeshResource> slotMeshes
    ) {
        ModelInfoParser.mergeSizeInfo(state.sizeInfo, ModelInfoParser.parseSizeInfo(equipmentDat.rawData()));
        state.meshResources.addAll(slotMeshes);
        if (!isWeaponSlot(slot)) {
            state.bodyMeshResources.addAll(slotMeshes);
        }
        state.actualModelIds.put(slot, activeId);

        Map<String, TextureSource> slotTextures = new LinkedHashMap<>();
        DatResourceScanner.collectTextureSources(equipmentDat.graph().rootDirectory(), equipmentDat.rawData(), slotTextures);
        state.textureSources.putAll(slotTextures);

        int slotMeshCount = 0;
        for (SkeletonMeshResource smr : slotMeshes) {
            slotMeshCount += smr.meshes().size();
        }
        state.slotLoadInfos.put(slot, new LoadedCharacter.SlotLoadInfo(
                requestedId,
                activeId,
                requestedId != 0 && activeId == 0 && fallbackAllowed,
                resolvedDatPath,
                slotMeshCount,
                slotTextures.size()
        ));
    }

    private static Map<ItemModelSlot, Integer> buildRequestedModelIds(ActorAppearance appearance) {
        Map<ItemModelSlot, Integer> requested = new LinkedHashMap<>();
        requested.put(ItemModelSlot.Face, ActorAppearance.stripSlotPrefix(appearance.faceId()));
        requested.put(ItemModelSlot.Head, ActorAppearance.stripSlotPrefix(appearance.head()));
        requested.put(ItemModelSlot.Body, ActorAppearance.stripSlotPrefix(appearance.body()));
        requested.put(ItemModelSlot.Hands, ActorAppearance.stripSlotPrefix(appearance.hands()));
        requested.put(ItemModelSlot.Legs, ActorAppearance.stripSlotPrefix(appearance.legs()));
        requested.put(ItemModelSlot.Feet, ActorAppearance.stripSlotPrefix(appearance.feet()));
        requested.put(ItemModelSlot.Main, ActorAppearance.stripSlotPrefix(appearance.mainWeapon()));
        requested.put(ItemModelSlot.Sub, ActorAppearance.stripSlotPrefix(appearance.subShield()));
        requested.put(ItemModelSlot.Range, ActorAppearance.stripSlotPrefix(appearance.ranged()));
        return requested;
    }

    private static boolean isArmorOrFaceSlot(ItemModelSlot slot) {
        return !isWeaponSlot(slot);
    }

    private static boolean isWeaponSlot(ItemModelSlot slot) {
        return slot == ItemModelSlot.Main || slot == ItemModelSlot.Sub || slot == ItemModelSlot.Range;
    }
}

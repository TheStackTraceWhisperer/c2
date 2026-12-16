package catalyst.client.desktop.ui;

import catalyst.domain.character.ActorAppearance;
import catalyst.dat.model.SkeletonMeshOcclusion;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.LoadedCharacter;
import imgui.ImGui;
import imgui.type.ImBoolean;
import imgui.type.ImInt;
import imgui.type.ImString;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private race, body-size, and 9-slot equipment model editor for {@link EquipmentDebugPanel}.
 */
final class EquipmentDebugSlotEditor {

    private static final RaceGenderConfig[] PLAYABLE_RACES = Arrays.stream(RaceGenderConfig.values())
            .filter(RaceGenderConfig::isPlayableRace)
            .toArray(RaceGenderConfig[]::new);
    private static final RaceGenderConfig[] ALL_RACES = RaceGenderConfig.values();
    private static final String[] SIZE_LABELS = {"S (0)", "M (1)", "L (2)"};

    private RaceGenderConfig selectedRace = RaceGenderConfig.HumeM;
    private int selectedSize = 1;
    private boolean includeNpcRaces = false;
    private boolean showHiddenWeaponSlots = false;

    private final EnumMap<ItemModelSlot, Integer> slotModelIds = new EnumMap<>(ItemModelSlot.class);
    private final EnumMap<ItemModelSlot, ImString> slotComboFilters = new EnumMap<>(ItemModelSlot.class);
    private final EnumMap<ItemModelSlot, ImInt> slotDirectInputs = new EnumMap<>(ItemModelSlot.class);

    private RaceGenderConfig indexedRace = null;
    private boolean indexingSlots = false;
    private Map<ItemModelSlot, List<Integer>> populatedIdsBySlot = Map.of();

    EquipmentDebugSlotEditor() {
        for (ItemModelSlot slot : ItemModelSlot.values()) {
            slotModelIds.put(slot, 0);
            slotComboFilters.put(slot, new ImString("", 32));
            slotDirectInputs.put(slot, new ImInt(0));
        }
    }

    RaceGenderConfig selectedRace() {
        return selectedRace;
    }

    void resetHiddenWeaponsAndIndexing() {
        showHiddenWeaponSlots = false;
    }

    void clearIndexingFlag() {
        indexingSlots = false;
    }

    void ensureRaceSlotsIndexed(EquipmentDebugAsyncLoader asyncLoader, Path ffxiRoot) {
        if (ffxiRoot == null || selectedRace == null || selectedRace == indexedRace || asyncLoader.isDisposed()) {
            return;
        }
        indexedRace = selectedRace;
        indexingSlots = true;
        populatedIdsBySlot = Map.of();

        boolean submitted = asyncLoader.requestSlotIndex(
                ffxiRoot,
                selectedRace,
                snapshot -> {
                    this.populatedIdsBySlot = snapshot;
                    this.indexingSlots = false;
                },
                ignored -> this.indexingSlots = false
        );
        if (!submitted) {
            indexingSlots = false;
        }
    }

    boolean renderRaceAndSizeSection() {
        boolean changed = renderRaceSelector();
        ImGui.text("Size:");
        for (int s = 0; s < SIZE_LABELS.length; s++) {
            ImGui.sameLine();
            if (ImGui.radioButton(SIZE_LABELS[s] + "##Size" + s, selectedSize == s) && selectedSize != s) {
                selectedSize = s;
                changed = true;
            }
        }
        return changed;
    }

    private boolean renderRaceSelector() {
        boolean changed = false;
        ImBoolean npcToggle = new ImBoolean(includeNpcRaces);
        if (ImGui.checkbox("Include NPC / Chocobo races", npcToggle)) {
            includeNpcRaces = npcToggle.get();
            if (!includeNpcRaces && !selectedRace.isPlayableRace()) {
                selectedRace = RaceGenderConfig.HumeM;
                changed = true;
            }
        }
        RaceGenderConfig[] choices = includeNpcRaces ? ALL_RACES : PLAYABLE_RACES;
        String[] labels = new String[choices.length];
        int currentIdx = 0;
        for (int i = 0; i < choices.length; i++) {
            labels[i] = choices[i].name() + " (" + choices[i].index + ")";
            if (choices[i] == selectedRace) {
                currentIdx = i;
            }
        }
        ImInt selection = new ImInt(currentIdx);
        if (ImGui.combo("Race", selection, labels)) {
            int idx = selection.get();
            if (idx >= 0 && idx < choices.length && choices[idx] != selectedRace) {
                selectedRace = choices[idx];
                sanitizeSlotsForRace(selectedRace);
                changed = true;
            }
        }
        return changed;
    }

    boolean renderEquipmentSlotsSection(CharacterInstance currentInstance) {
        boolean changed = false;
        if (indexingSlots) {
            ImGui.textDisabled("Indexing populated retail DATs for " + selectedRace.name() + "...");
        }
        ImBoolean showHiddenWep = new ImBoolean(showHiddenWeaponSlots);
        if (ImGui.checkbox("Show hidden weapon slots (wep2)", showHiddenWep)) {
            showHiddenWeaponSlots = showHiddenWep.get();
            changed = true;
        }
        Map<ItemModelSlot, LoadedCharacter.SlotLoadInfo> slotInfos =
                (currentInstance != null && currentInstance.getCharacter() != null)
                        ? currentInstance.getCharacter().slotLoadInfos()
                        : Map.of();
        for (ItemModelSlot slot : ItemModelSlot.values()) {
            changed |= EquipmentSlotRowRenderer.renderRow(
                    selectedRace,
                    slot,
                    slotModelIds.getOrDefault(slot, 0),
                    populatedIdsBySlot.getOrDefault(slot, List.of()),
                    slotComboFilters.get(slot),
                    slotDirectInputs.get(slot),
                    slotInfos.get(slot),
                    this::setSlotModelId);
        }
        return changed;
    }

    void applyAppearanceToControls(ActorAppearance appearance) {
        ActorAppearance resolved = EquipmentSlotModelSupport.resolveAppearance(appearance);
        RaceGenderConfig race = EquipmentSlotModelSupport.resolveRace(resolved);
        this.selectedRace = race;
        if (!race.isPlayableRace()) {
            this.includeNpcRaces = true;
        }
        this.selectedSize = Math.clamp(resolved.size(), 0, 2);

        EquipmentSlotModelSupport.applySlotsFromAppearance(resolved, this::setSlotModelId);
        sanitizeSlotsForRace(race);
    }

    ActorAppearance buildAppearance() {
        return EquipmentSlotModelSupport.toAppearance(selectedRace, selectedSize, slotModelIds);
    }

    int activeHiddenWeaponMask() {
        return showHiddenWeaponSlots ? 0 : SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK;
    }

    private void setSlotModelId(ItemModelSlot slot, int modelId) {
        int clamped = Math.clamp(modelId, 0, 0x0FFF);
        slotModelIds.put(slot, clamped);
        slotDirectInputs.get(slot).set(clamped);
    }

    private void sanitizeSlotsForRace(RaceGenderConfig race) {
        if (race.isChocobo()) {
            setSlotModelId(ItemModelSlot.Face, 0);
        }
        if (race.isNpcRace()) {
            setSlotModelId(ItemModelSlot.Main, 0);
            setSlotModelId(ItemModelSlot.Sub, 0);
            setSlotModelId(ItemModelSlot.Range, 0);
        }
    }
}

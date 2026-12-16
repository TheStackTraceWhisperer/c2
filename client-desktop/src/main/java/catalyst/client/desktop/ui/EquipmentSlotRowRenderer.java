package catalyst.client.desktop.ui;

import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.LoadedCharacter;
import imgui.ImGui;
import imgui.flag.ImGuiInputTextFlags;
import imgui.type.ImInt;
import imgui.type.ImString;

import java.util.List;
import java.util.Locale;
import java.util.function.ObjIntConsumer;

/**
 * Package-private equipment slot row renderer, populated-ID stepper, and tooltip helper
 * extracted from {@link EquipmentDebugSlotEditor}.
 */
final class EquipmentSlotRowRenderer {

    private EquipmentSlotRowRenderer() {
    }

    static boolean renderRow(
            RaceGenderConfig selectedRace,
            ItemModelSlot slot,
            int currentId,
            List<Integer> populated,
            ImString comboFilter,
            ImInt directInput,
            LoadedCharacter.SlotLoadInfo loadInfo,
            ObjIntConsumer<ItemModelSlot> onModelChanged
    ) {
        boolean disabled = EquipmentSlotModelSupport.isSlotDisabledForRace(selectedRace, slot);
        ImGui.pushID(slot.name());
        if (disabled) {
            ImGui.beginDisabled(true);
        }
        ImGui.alignTextToFramePadding();
        ImGui.text(String.format("%-6s", slot.name()));
        ImGui.sameLine();

        boolean changed = renderStepperButtons(slot, currentId, populated, onModelChanged);
        ImGui.sameLine();
        changed |= renderModelCombo(
                slot, currentId, populated, EquipmentSlotModelSupport.slotUsesNoneLabel(slot),
                comboFilter, onModelChanged);
        ImGui.sameLine();
        changed |= renderDirectInput(slot, currentId, directInput, onModelChanged);
        ImGui.sameLine();
        if (ImGui.smallButton("0") && currentId != 0) {
            onModelChanged.accept(slot, 0);
            changed = true;
        }
        if (disabled) {
            ImGui.endDisabled();
        }
        ImGui.sameLine();
        EquipmentSlotStatusBadge.render(slot, disabled, loadInfo);
        ImGui.popID();
        return changed;
    }

    private static boolean renderStepperButtons(
            ItemModelSlot slot,
            int currentId,
            List<Integer> populated,
            ObjIntConsumer<ItemModelSlot> onModelChanged
    ) {
        boolean changed = false;
        if (ImGui.smallButton("<")) {
            int nextId = EquipmentSlotModelSupport.stepPopulatedId(populated, currentId, -1, true);
            if (nextId != currentId) {
                onModelChanged.accept(slot, nextId);
                changed = true;
            }
        }
        ImGui.sameLine();
        if (ImGui.smallButton(">")) {
            int nextId = EquipmentSlotModelSupport.stepPopulatedId(populated, currentId, +1, true);
            if (nextId != currentId) {
                onModelChanged.accept(slot, nextId);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean renderModelCombo(
            ItemModelSlot slot,
            int currentId,
            List<Integer> populated,
            boolean usesNoneLabel,
            ImString filter,
            ObjIntConsumer<ItemModelSlot> onModelChanged
    ) {
        ImGui.setNextItemWidth(110.0f);
        String zeroLabel = usesNoneLabel ? "0 (None)" : "0 (Default)";
        String preview = currentId == 0 ? zeroLabel
                : "#" + currentId + (populated.isEmpty() ? "" : " (" + populated.size() + ")");
        if (!ImGui.beginCombo("##combo", preview)) {
            return false;
        }
        boolean changed = renderComboItems(slot, currentId, populated, zeroLabel, filter, onModelChanged);
        ImGui.endCombo();
        return changed;
    }

    private static boolean renderComboItems(
            ItemModelSlot slot,
            int currentId,
            List<Integer> populated,
            String zeroLabel,
            ImString filter,
            ObjIntConsumer<ItemModelSlot> onModelChanged
    ) {
        boolean changed = false;
        ImGui.setNextItemWidth(-1.0f);
        ImGui.inputTextWithHint("##filter", "Filter ID...", filter);
        String filterText = filter.get().trim();
        String lowerFilter = filterText.toLowerCase(Locale.ROOT);

        if ((filterText.isEmpty() || zeroLabel.toLowerCase(Locale.ROOT).contains(lowerFilter))
                && ImGui.selectable(zeroLabel, currentId == 0) && currentId != 0) {
            onModelChanged.accept(slot, 0);
            changed = true;
        }
        for (int candidate : populated) {
            if (candidate == 0 || (!filterText.isEmpty() && !Integer.toString(candidate).contains(filterText))) {
                continue;
            }
            if (ImGui.selectable("#" + candidate, candidate == currentId) && candidate != currentId) {
                onModelChanged.accept(slot, candidate);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean renderDirectInput(
            ItemModelSlot slot,
            int currentId,
            ImInt direct,
            ObjIntConsumer<ItemModelSlot> onModelChanged
    ) {
        ImGui.setNextItemWidth(68.0f);
        boolean enterPressed = ImGui.inputInt("##raw", direct, 0, 0, ImGuiInputTextFlags.EnterReturnsTrue);
        if (enterPressed || ImGui.isItemDeactivatedAfterEdit()) {
            int clamped = Math.clamp(direct.get(), 0, 0x0FFF);
            direct.set(clamped);
            if (clamped != currentId) {
                onModelChanged.accept(slot, clamped);
                return true;
            }
        } else if (ImGui.isItemDeactivated() && direct.get() != currentId) {
            direct.set(currentId);
        }
        return false;
    }
}

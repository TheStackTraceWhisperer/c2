package catalyst.client.desktop.ui;

import catalyst.dat.tables.ItemModelSlot;
import catalyst.client.engine.character.LoadedCharacter;
import imgui.ImGui;

/**
 * Package-private equipment slot load-status badge and tooltip renderer
 * extracted from {@link EquipmentSlotRowRenderer}.
 */
final class EquipmentSlotStatusBadge {

    private EquipmentSlotStatusBadge() {
    }

    static void render(
            ItemModelSlot slot,
            boolean disabled,
            LoadedCharacter.SlotLoadInfo info
    ) {
        if (disabled) {
            ImGui.textDisabled("N/A");
            return;
        }
        if (info == null) {
            ImGui.textDisabled("--");
            return;
        }
        if (info.fallbackToZero()) {
            ImGui.textColored(1.0f, 0.72f, 0.2f, 1.0f,
                    String.format("[FALLBACK->0] M:%d T:%d", info.meshCount(), info.textureCount()));
        } else if (EquipmentSlotModelSupport.slotUsesNoneLabel(slot) && info.requestedId() == 0) {
            ImGui.textDisabled("None");
        } else if (info.meshCount() == 0 && info.requestedId() != 0) {
            ImGui.textColored(1.0f, 0.45f, 0.45f, 1.0f, "[EMPTY]");
        } else {
            ImGui.textColored(0.55f, 0.92f, 0.65f, 1.0f,
                    String.format("#%d M:%d T:%d", info.actualId(), info.meshCount(), info.textureCount()));
        }
        renderTooltip(slot, info);
    }

    private static void renderTooltip(ItemModelSlot slot, LoadedCharacter.SlotLoadInfo info) {
        if (!ImGui.isItemHovered()) {
            return;
        }
        ImGui.beginTooltip();
        ImGui.text("Slot: " + slot.name());
        ImGui.text("Requested ID: " + info.requestedId() + "  |  Actual ID: " + info.actualId());
        if (info.fallbackToZero()) {
            ImGui.textColored(1.0f, 0.72f, 0.2f, 1.0f, "Fell back to default model 0");
        }
        ImGui.text("Meshes: " + info.meshCount() + "  |  Textures: " + info.textureCount());
        ImGui.text("DAT: " + (info.datPath() != null ? info.datPath() : "(none)"));
        ImGui.endTooltip();
    }
}

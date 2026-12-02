package com.example.client.desktop.ui;

import com.example.client.desktop.concurrent.TaskSchedulerService;
import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.ffxi.tables.ItemModelSlot;
import com.ffxi.tables.RaceGenderConfig;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.ClipCategory;
import com.ffxi.viewer.CharacterAssetCache;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentDebugPanelTest {

    @Test
    @DisplayName("Visibility toggle and hidden early-return work safely without an ImGui context")
    void testVisibilityAndHiddenEarlyReturn() {
        TaskSchedulerService scheduler = new TaskSchedulerService();
        try (EquipmentDebugPanel panel = new EquipmentDebugPanel(scheduler)) {
            assertFalse(panel.isVisible());
            // Must early-return cleanly without touching ImGui when not visible
            assertDoesNotThrow(() -> panel.render(null, null, null, null, null, null));

            panel.toggle();
            assertTrue(panel.isVisible());
            panel.toggle();
            assertFalse(panel.isVisible());
        }
    }

    @Test
    @DisplayName("stepPopulatedId advances and wraps cleanly across populated armor and weapon IDs")
    void testStepPopulatedId() {
        List<Integer> armorIds = List.of(0, 5, 12, 28);
        assertEquals(5, EquipmentDebugPanel.stepPopulatedId(armorIds, 0, +1, false));
        assertEquals(28, EquipmentDebugPanel.stepPopulatedId(armorIds, 12, +1, false));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(armorIds, 28, +1, false)); // wrap forward
        assertEquals(28, EquipmentDebugPanel.stepPopulatedId(armorIds, 0, -1, false)); // wrap backward
        assertEquals(12, EquipmentDebugPanel.stepPopulatedId(armorIds, 20, -1, false)); // from unpopulated ID
        assertEquals(28, EquipmentDebugPanel.stepPopulatedId(armorIds, 20, +1, false));

        // Weapon slots include 0 (None) at start even if populatedIds starts at 1
        List<Integer> weaponIds = List.of(1, 4, 9);
        assertEquals(1, EquipmentDebugPanel.stepPopulatedId(weaponIds, 0, +1, true));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(weaponIds, 9, +1, true)); // wrap to None
        assertEquals(9, EquipmentDebugPanel.stepPopulatedId(weaponIds, 0, -1, true)); // wrap backward from None
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(weaponIds, 1, -1, true));

        // Fallback stepping when index has not finished yet
        assertEquals(1, EquipmentDebugPanel.stepPopulatedId(List.of(), 0, +1, false));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(List.of(), 0, -1, false));

        // Head / armor slots with allowZero=true can step back to 0 even if populatedIds omits 0,
        // and do not duplicate 0 when populatedIds already starts at 0
        List<Integer> headIds = List.of(1, 2, 4);
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(headIds, 1, -1, true));
        assertEquals(4, EquipmentDebugPanel.stepPopulatedId(headIds, 0, -1, true));
        assertEquals(1, EquipmentDebugPanel.stepPopulatedId(headIds, 0, +1, true));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(headIds, 4, +1, true));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(armorIds, 5, -1, true));
        assertEquals(0, EquipmentDebugPanel.stepPopulatedId(armorIds, 28, +1, true));
    }

    @Test
    @DisplayName("slotUsesNoneLabel distinguishes unequip slots (Head, Main, Sub, Range) from default-mesh slots")
    void testSlotUsesNoneLabel() {
        assertTrue(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Head));
        assertTrue(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Main));
        assertTrue(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Sub));
        assertTrue(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Range));

        assertFalse(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Face));
        assertFalse(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Body));
        assertFalse(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Hands));
        assertFalse(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Legs));
        assertFalse(EquipmentDebugPanel.slotUsesNoneLabel(ItemModelSlot.Feet));
    }

    @Test
    @DisplayName("applyAppearanceToControls and buildAppearance preserve playable gear and sanitize NPC/Chocobo slots")
    void testAppearanceControlsAndRaceSanitization() {
        TaskSchedulerService scheduler = new TaskSchedulerService();
        try (EquipmentDebugPanel panel = new EquipmentDebugPanel(scheduler)) {
            ActorAppearance elvaan = new ActorAppearance(
                    ActorLookType.EQUIPPED, RaceGenderConfig.ElvaanM.index, 8,
                    4124, 8220, 12316, 16412, 20508, 24576 + 15, 28672 + 7, 32768 + 3,
                    0, 2, 0, 0, 0
            );
            panel.applyAppearanceToControls(elvaan);
            ActorAppearance built = panel.buildAppearance();
            assertEquals(ActorLookType.EQUIPPED, built.lookType());
            assertEquals(RaceGenderConfig.ElvaanM.index, built.raceId());
            assertEquals(8, built.faceId());
            assertEquals(28, built.head());
            assertEquals(28, built.body());
            assertEquals(15, built.mainWeapon());
            assertEquals(7, built.subShield());
            assertEquals(3, built.ranged());
            assertEquals(2, built.size());

            // Chocobo sanitizes Face and weapon slots and produces CHOCOBO lookType
            ActorAppearance chocobo = new ActorAppearance(
                    ActorLookType.CHOCOBO, RaceGenderConfig.Chocobo.index,
                    4, 1, 2, 3, 4, 5, 10, 11, 12,
                    0, 1, 0, 0, 0
            );
            panel.applyAppearanceToControls(chocobo);
            ActorAppearance builtChocobo = panel.buildAppearance();
            assertEquals(ActorLookType.CHOCOBO, builtChocobo.lookType());
            assertEquals(0, builtChocobo.faceId());
            assertEquals(0, builtChocobo.mainWeapon());
            assertEquals(0, builtChocobo.subShield());
            assertEquals(0, builtChocobo.ranged());
            assertEquals(2, builtChocobo.body());
        }
    }

    @Test
    @DisplayName("matchesClipFilter groups Locomotion, Sit & Rest, Emotes, and searches by display name or raw ID")
    void testMatchesClipFilter() {
        AnimationClipEntry run = new AnimationClipEntry("run", "Run", ClipCategory.LOCOMOTION, null, null, 0.8f);
        AnimationClipEntry sit = new AnimationClipEntry("si1", "Sitting", ClipCategory.SIT_REST, null, null, 1.0f);
        AnimationClipEntry wave = new AnimationClipEntry("wav", "Wave", ClipCategory.EMOTE, null, null, 1.5f);

        assertTrue(EquipmentDebugPanel.matchesClipFilter(run, "", EquipmentDebugPanel.ClipFilterGroup.LOCOMOTION));
        assertFalse(EquipmentDebugPanel.matchesClipFilter(wave, "", EquipmentDebugPanel.ClipFilterGroup.LOCOMOTION));
        assertTrue(EquipmentDebugPanel.matchesClipFilter(sit, "sit", EquipmentDebugPanel.ClipFilterGroup.SIT_REST));
        assertTrue(EquipmentDebugPanel.matchesClipFilter(wave, "wav", EquipmentDebugPanel.ClipFilterGroup.EMOTES));
        assertTrue(EquipmentDebugPanel.matchesClipFilter(wave, "WAVE", EquipmentDebugPanel.ClipFilterGroup.ALL));
        assertFalse(EquipmentDebugPanel.matchesClipFilter(wave, "dance", EquipmentDebugPanel.ClipFilterGroup.EMOTES));
        assertTrue(EquipmentDebugPanel.matchesClipFilter(sit, "si1", EquipmentDebugPanel.ClipFilterGroup.ALL_RAW));
    }

    @Test
    @DisplayName("unloadLocalModel invokes callback and dispose is idempotent and suppresses subsequent swaps")
    void testUnloadAndDisposeLifecycle() {
        TaskSchedulerService scheduler = new TaskSchedulerService();
        EquipmentDebugPanel panel = new EquipmentDebugPanel(scheduler);
        AtomicInteger unloadCount = new AtomicInteger();

        panel.unloadLocalModel(unloadCount::incrementAndGet);
        assertEquals(1, unloadCount.get());

        panel.dispose();
        panel.dispose(); // idempotent

        try (CharacterAssetCache cache = new CharacterAssetCache()) {
            AtomicInteger swapCallbacks = new AtomicInteger();
            panel.requestSwap(
                    Path.of("/nonexistent"),
                    cache,
                    ActorAppearance.forPlayer(1, 0, 1),
                    panel.activeHiddenWeaponMask(),
                    inst -> swapCallbacks.incrementAndGet()
            );
            scheduler.processForegroundTasks();
            assertEquals(0, swapCallbacks.get(), "Disposed panel must ignore subsequent swap requests");
        }
    }
}

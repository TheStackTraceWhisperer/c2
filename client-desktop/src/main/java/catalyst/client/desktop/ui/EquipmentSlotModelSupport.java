package catalyst.client.desktop.ui;

import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;

import java.util.List;
import java.util.Map;
import java.util.function.ObjIntConsumer;

/**
 * Pure equipment slot ID stepping, race-slot constraints, and appearance mapping rules
 * extracted from {@link EquipmentDebugSlotEditor} and {@link EquipmentSlotRowRenderer}.
 */
final class EquipmentSlotModelSupport {

    private EquipmentSlotModelSupport() {
    }

    static int stepPopulatedId(List<Integer> populatedIds, int currentId, int delta, boolean allowZero) {
        if (delta == 0) {
            return currentId;
        }
        if (populatedIds == null || populatedIds.isEmpty()) {
            return Math.max(0, currentId + (delta > 0 ? 1 : -1));
        }
        boolean prependZero = allowZero && populatedIds.getFirst() != 0;
        return delta > 0
                ? stepForward(populatedIds, currentId, prependZero)
                : stepBackward(populatedIds, currentId, prependZero);
    }

    private static int stepForward(List<Integer> populatedIds, int currentId, boolean prependZero) {
        int totalSize = populatedIds.size() + (prependZero ? 1 : 0);
        for (int i = 0; i < totalSize; i++) {
            int val = (prependZero && i == 0) ? 0 : populatedIds.get(prependZero ? i - 1 : i);
            if (val > currentId) {
                return val;
            }
        }
        return prependZero ? 0 : populatedIds.getFirst();
    }

    private static int stepBackward(List<Integer> populatedIds, int currentId, boolean prependZero) {
        int totalSize = populatedIds.size() + (prependZero ? 1 : 0);
        for (int i = totalSize - 1; i >= 0; i--) {
            int val = (prependZero && i == 0) ? 0 : populatedIds.get(prependZero ? i - 1 : i);
            if (val < currentId) {
                return val;
            }
        }
        return populatedIds.getLast();
    }

    static boolean isWeaponSlot(ItemModelSlot slot) {
        return slot == ItemModelSlot.Main || slot == ItemModelSlot.Sub || slot == ItemModelSlot.Range;
    }

    static boolean slotUsesNoneLabel(ItemModelSlot slot) {
        return slot == ItemModelSlot.Head || isWeaponSlot(slot);
    }

    static boolean isSlotDisabledForRace(RaceGenderConfig race, ItemModelSlot slot) {
        if (race == null || slot == null) {
            return true;
        }
        if (race.isChocobo() && slot == ItemModelSlot.Face) {
            return true;
        }
        return race.isNpcRace() && isWeaponSlot(slot);
    }

    static ActorAppearance resolveAppearance(ActorAppearance appearance) {
        return (appearance != null && appearance.lookType() != ActorLookType.NONE)
                ? appearance
                : ActorAppearance.forPlayer(RaceGenderConfig.HumeM.index, 0, 1);
    }

    static RaceGenderConfig resolveRace(ActorAppearance resolved) {
        return (resolved.lookType() == ActorLookType.CHOCOBO)
                ? RaceGenderConfig.fromRaceIdOrDefault(resolved.raceId(), RaceGenderConfig.Chocobo)
                : RaceGenderConfig.fromRaceIdOrDefault(resolved.raceId(), RaceGenderConfig.HumeM);
    }

    static void applySlotsFromAppearance(ActorAppearance resolved, ObjIntConsumer<ItemModelSlot> slotSetter) {
        slotSetter.accept(ItemModelSlot.Face, ActorAppearance.stripSlotPrefix(resolved.faceId()));
        slotSetter.accept(ItemModelSlot.Head, ActorAppearance.stripSlotPrefix(resolved.head()));
        slotSetter.accept(ItemModelSlot.Body, ActorAppearance.stripSlotPrefix(resolved.body()));
        slotSetter.accept(ItemModelSlot.Hands, ActorAppearance.stripSlotPrefix(resolved.hands()));
        slotSetter.accept(ItemModelSlot.Legs, ActorAppearance.stripSlotPrefix(resolved.legs()));
        slotSetter.accept(ItemModelSlot.Feet, ActorAppearance.stripSlotPrefix(resolved.feet()));
        slotSetter.accept(ItemModelSlot.Main, ActorAppearance.stripSlotPrefix(resolved.mainWeapon()));
        slotSetter.accept(ItemModelSlot.Sub, ActorAppearance.stripSlotPrefix(resolved.subShield()));
        slotSetter.accept(ItemModelSlot.Range, ActorAppearance.stripSlotPrefix(resolved.ranged()));
    }

    static ActorAppearance toAppearance(
            RaceGenderConfig selectedRace,
            int selectedSize,
            Map<ItemModelSlot, Integer> slotModelIds
    ) {
        ActorLookType lookType = selectedRace.isChocobo() ? ActorLookType.CHOCOBO : ActorLookType.EQUIPPED;
        return new ActorAppearance(
                lookType, selectedRace.index,
                slotModelIds.getOrDefault(ItemModelSlot.Face, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Head, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Body, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Hands, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Legs, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Feet, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Main, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Sub, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Range, 0),
                0, selectedSize, 0, 0, 0
        );
    }
}

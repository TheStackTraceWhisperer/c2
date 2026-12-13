package com.example.asset.interaction;

import java.util.List;
import java.util.Optional;

/**
 * Categorized catalog of RID interaction volumes parsed from a zone DAT:
 * zonelines ({@code z*}), doors ({@code _}), elevator shafts ({@code @}), and sub-area triggers ({@code m}/{@code M}).
 */
public record ZoneVolumeCatalog(
        List<ZoneInteraction> allInteractions,
        List<ZoneInteraction> zoneLines,
        List<ZoneInteraction> doors,
        List<ZoneInteraction> lifts,
        List<ZoneInteraction> subAreaTriggers
) {

    public static final ZoneVolumeCatalog EMPTY =
            new ZoneVolumeCatalog(List.of(), List.of(), List.of(), List.of(), List.of());

    public ZoneVolumeCatalog {
        allInteractions = allInteractions != null ? List.copyOf(allInteractions) : List.of();
        zoneLines = zoneLines != null ? List.copyOf(zoneLines) : List.of();
        doors = doors != null ? List.copyOf(doors) : List.of();
        lifts = lifts != null ? List.copyOf(lifts) : List.of();
        subAreaTriggers = subAreaTriggers != null ? List.copyOf(subAreaTriggers) : List.of();
    }

    public static ZoneVolumeCatalog parse(byte[] datBytes) {
        return fromInteractions(ZoneInteractionParser.parseInteractions(datBytes));
    }

    public static ZoneVolumeCatalog fromInteractions(List<ZoneInteraction> interactions) {
        if (interactions == null || interactions.isEmpty()) {
            return EMPTY;
        }
        List<ZoneInteraction> zones = interactions.stream()
                .filter(i -> i.isZoneLine() || i.isZoneEntrance())
                .toList();
        List<ZoneInteraction> doorList = interactions.stream()
                .filter(ZoneInteraction::isDoor)
                .toList();
        List<ZoneInteraction> liftList = interactions.stream()
                .filter(ZoneInteraction::isLift)
                .toList();
        List<ZoneInteraction> subAreas = interactions.stream()
                .filter(ZoneInteraction::isSubAreaTrigger)
                .toList();
        return new ZoneVolumeCatalog(interactions, zones, doorList, liftList, subAreas);
    }

    public Optional<Integer> findSubAreaAt(float x, float y, float z) {
        for (ZoneInteraction trigger : subAreaTriggers) {
            if (trigger.ridClass() == 0 && trigger.containsOriented(x, y, z)) {
                return Optional.of(trigger.getParam());
            }
        }
        return Optional.empty();
    }

    public boolean declaresSubArea(int subAreaId) {
        for (ZoneInteraction trigger : subAreaTriggers) {
            if (trigger.getParam() == subAreaId) {
                return true;
            }
        }
        return false;
    }
}

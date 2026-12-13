package com.example.zone.spatial;

import com.example.asset.interaction.ZoneInteraction;
import com.example.asset.interaction.ZoneVolumeCatalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks entity enter/leave transitions across {@link TriggerVolume} regions.
 */
public final class ZoneTriggerTracker {

    public enum TransitionType {
        ENTER,
        LEAVE
    }

    public record TriggerEvent(long entityId, TriggerVolume volume, TransitionType type) {
    }

    private final List<TriggerVolume> volumes = new CopyOnWriteArrayList<>();
    private final Map<Long, Set<String>> activeByEntity = new ConcurrentHashMap<>();

    public void registerVolume(TriggerVolume volume) {
        if (volume != null) {
            volumes.add(volume);
        }
    }

    public void registerSubAreaTriggers(ZoneVolumeCatalog catalog) {
        if (catalog == null) {
            return;
        }
        int idx = 0;
        for (ZoneInteraction trigger : catalog.subAreaTriggers()) {
            if (trigger.ridClass() != 0) {
                continue;
            }
            float halfX = Math.max(0.5f, Math.abs(trigger.getSize().x()) * 0.5f);
            float halfY = Math.max(1.0f, Math.abs(trigger.getSize().y()) * 0.5f);
            float halfZ = Math.max(0.5f, Math.abs(trigger.getSize().z()) * 0.5f);
            float yaw = (float) -Math.toDegrees(trigger.getOrientation().y());
            String id = trigger.getSourceId() + "#" + trigger.getParam() + "#" + (idx++);
            volumes.add(TriggerVolume.cuboid(
                    id,
                    trigger.getParam(),
                    trigger.getPosition().x(),
                    trigger.getPosition().y(),
                    trigger.getPosition().z(),
                    halfX,
                    halfY,
                    halfZ,
                    yaw
            ));
        }
    }

    public List<TriggerVolume> volumes() {
        return List.copyOf(volumes);
    }

    public Set<String> activeVolumeIds(long entityId) {
        Set<String> active = activeByEntity.get(entityId);
        return active == null ? Set.of() : Set.copyOf(active);
    }

    public List<TriggerEvent> updateEntity(long entityId, float x, float y, float z) {
        if (volumes.isEmpty()) {
            return List.of();
        }
        Set<String> previous = activeByEntity.getOrDefault(entityId, Set.of());
        Set<String> current = new HashSet<>();
        List<TriggerEvent> events = new ArrayList<>();

        for (TriggerVolume vol : volumes) {
            if (vol.contains(x, y, z)) {
                current.add(vol.id());
                if (!previous.contains(vol.id())) {
                    events.add(new TriggerEvent(entityId, vol, TransitionType.ENTER));
                }
            } else if (previous.contains(vol.id())) {
                events.add(new TriggerEvent(entityId, vol, TransitionType.LEAVE));
            }
        }

        if (current.isEmpty()) {
            activeByEntity.remove(entityId);
        } else {
            activeByEntity.put(entityId, current);
        }
        return events;
    }

    public void removeEntity(long entityId) {
        activeByEntity.remove(entityId);
    }
}

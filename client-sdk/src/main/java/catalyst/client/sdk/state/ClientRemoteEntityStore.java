package catalyst.client.sdk.state;

import catalyst.client.sdk.interp.EntityInterpolationBuffer;
import catalyst.client.sdk.interp.InterpolatedEntityState;
import catalyst.client.sdk.interp.InterpolationSnapshot;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.ZoneStateDeltaMessage;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Package-private AoI remote entity registry and interpolation buffer store for {@link ClientState}.
 */
final class ClientRemoteEntityStore<E> {

    interface EntityAdapter<E> {
        E onSpawn(EntitySpawnRecord spawn);

        E onMove(E existing, EntityMovementUpdate update);

        InterpolatedEntityState toFallbackState(E entity);
    }

    private final EntityAdapter<E> adapter;
    private final Map<Long, E> remoteEntities = new ConcurrentHashMap<>();
    private final Map<Long, EntityInterpolationBuffer> interpolationBuffers = new ConcurrentHashMap<>();

    ClientRemoteEntityStore(EntityAdapter<E> adapter) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    Map<Long, E> remoteEntities() {
        return remoteEntities;
    }

    void applySpawn(EntitySpawnRecord spawn, long now) {
        remoteEntities.put(spawn.characterId(), adapter.onSpawn(spawn));
        EntityInterpolationBuffer buffer =
                interpolationBuffers.computeIfAbsent(spawn.characterId(), id -> new EntityInterpolationBuffer());
        buffer.pushSnapshot(new InterpolationSnapshot(
                now, spawn.x(), spawn.y(), spawn.z(),
                spawn.vx(), spawn.vy(), spawn.vz(),
                spawn.yaw(), spawn.pitch(), 0
        ));
    }

    boolean applyMovement(EntityMovementUpdate update, long now) {
        E updated = remoteEntities.computeIfPresent(
                update.characterId(), (id, old) -> adapter.onMove(old, update));
        if (updated == null) {
            return false;
        }
        EntityInterpolationBuffer buffer =
                interpolationBuffers.computeIfAbsent(update.characterId(), id -> new EntityInterpolationBuffer());
        buffer.pushSnapshot(new InterpolationSnapshot(
                now, update.x(), update.y(), update.z(),
                update.vx(), update.vy(), update.vz(),
                update.yaw(), update.pitch(), update.moveFlags()
        ));
        return true;
    }

    void applyDespawn(long characterId) {
        remoteEntities.remove(characterId);
        interpolationBuffers.remove(characterId);
    }

    void applyDelta(ZoneStateDeltaMessage delta, long now) {
        if (delta.spawns() != null) {
            for (EntitySpawnRecord spawn : delta.spawns()) {
                applySpawn(spawn, now);
            }
        }
        if (delta.updates() != null) {
            for (EntityMovementUpdate update : delta.updates()) {
                applyMovement(update, now);
            }
        }
        if (delta.despawns() != null) {
            for (Long despawnId : delta.despawns()) {
                if (despawnId != null) {
                    applyDespawn(despawnId);
                }
            }
        }
    }

    InterpolatedEntityState sampleInterpolatedEntity(long characterId, long currentClientTimeMs) {
        EntityInterpolationBuffer buffer = interpolationBuffers.get(characterId);
        if (buffer != null) {
            return buffer.sample(currentClientTimeMs);
        }
        E raw = remoteEntities.get(characterId);
        return raw == null ? null : adapter.toFallbackState(raw);
    }

    void clear() {
        remoteEntities.clear();
        interpolationBuffers.clear();
    }
}

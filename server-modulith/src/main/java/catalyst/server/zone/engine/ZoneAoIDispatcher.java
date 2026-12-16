package catalyst.server.zone.engine;

import catalyst.server.core.SessionContext;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import catalyst.server.zone.spatial.SpatialGrid;
import catalyst.server.zone.state.ZoneEntityState;
import io.netty.channel.ChannelHandlerContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static catalyst.protocol.EventLoopTasks.runOnChannelEventLoop;

/**
 * Area-of-Interest delta computation and network dispatch helper for {@link ZoneSimulationEngine}.
 */
final class ZoneAoIDispatcher {

    private record AoIDelta(
            List<EntitySpawnRecord> spawns,
            List<EntityMovementUpdate> updates,
            List<Long> despawns
    ) {
        boolean isEmpty() {
            return spawns.isEmpty() && updates.isEmpty() && despawns.isEmpty();
        }
    }

    private ZoneAoIDispatcher() {
    }

    static void sendPlayerMovementResponse(
            ChannelHandlerContext ctx,
            long sid,
            long charId,
            ZoneEntityState state,
            long tickNumber,
            long clientTick,
            boolean reconciled
    ) {
        if (ctx == null) {
            return;
        }
        PlayerMovementResponse response = new PlayerMovementResponse(
                charId,
                state.getX(), state.getY(), state.getZ(),
                state.getVx(), state.getVy(), state.getVz(),
                state.getYaw(), state.getPitch(),
                state.getMoveFlags(),
                tickNumber,
                clientTick,
                reconciled
        );
        runOnChannelEventLoop(ctx, () -> {
            if (ctx.channel() != null) {
                ctx.channel().attr(SessionContext.SESSION_ID).set(sid);
                ctx.channel().attr(SessionContext.CHARACTER_ID).set(charId);
            }
            ctx.writeAndFlush(response);
        });
    }

    static void broadcastAoIDeltas(
            Map<Long, ZoneEntityState> entities,
            SpatialGrid spatialGrid,
            long tickNumber
    ) {
        for (ZoneEntityState observer : entities.values()) {
            ChannelHandlerContext ctx = observer.getChannelContext();
            if (observer.isNpc() || ctx == null || ctx.channel() == null || !ctx.channel().isActive()) {
                continue;
            }
            AoIDelta delta = computeObserverDelta(observer, entities, spatialGrid);
            if (!delta.isEmpty()) {
                dispatchObserverDeltas(observer, ctx, delta, tickNumber);
            }
        }
        for (ZoneEntityState entity : entities.values()) {
            entity.setNetworkDirty(false);
        }
    }

    private static AoIDelta computeObserverDelta(
            ZoneEntityState observer,
            Map<Long, ZoneEntityState> entities,
            SpatialGrid spatialGrid
    ) {
        Set<Long> nearbyCharIds = spatialGrid.getNearbyEntities(observer.getX(), observer.getZ());
        Set<Long> known = observer.getKnownEntities();
        List<EntitySpawnRecord> spawns = new ArrayList<>();
        List<EntityMovementUpdate> updates = new ArrayList<>();
        List<Long> despawns = new ArrayList<>();

        for (Long neighborId : nearbyCharIds) {
            if (neighborId.equals(observer.getCharacterId())) {
                continue;
            }
            ZoneEntityState neighbor = entities.get(neighborId);
            if (neighbor == null) {
                continue;
            }
            if (!known.contains(neighborId)) {
                spawns.add(ZoneDatVolumeHelper.toSpawnRecord(neighbor));
            } else if (neighbor.isNetworkDirty()) {
                updates.add(ZoneDatVolumeHelper.toMovementUpdate(neighbor));
            }
        }

        for (Long knownId : known) {
            if (!nearbyCharIds.contains(knownId) || !entities.containsKey(knownId)) {
                despawns.add(knownId);
            }
        }
        return new AoIDelta(spawns, updates, despawns);
    }

    private static void dispatchObserverDeltas(
            ZoneEntityState observer,
            ChannelHandlerContext ctx,
            AoIDelta delta,
            long tickNumber
    ) {
        Set<Long> known = observer.getKnownEntities();
        List<EntitySpawnRecord> spawns = delta.spawns();
        List<EntityMovementUpdate> updates = delta.updates();
        List<Long> despawns = delta.despawns();

        int spawnIdx = 0;
        int updateIdx = 0;
        int despawnIdx = 0;
        while (spawnIdx < spawns.size() || updateIdx < updates.size() || despawnIdx < despawns.size()) {
            if (!ctx.channel().isActive()) {
                break;
            }
            int spawnEnd = Math.min(spawnIdx + ZoneSimulationEngine.MAX_SPAWNS_PER_DELTA, spawns.size());
            int updateEnd = Math.min(updateIdx + ZoneSimulationEngine.MAX_UPDATES_PER_DELTA, updates.size());
            int despawnEnd = Math.min(despawnIdx + ZoneSimulationEngine.MAX_DESPAWNS_PER_DELTA, despawns.size());

            List<EntitySpawnRecord> spawnChunk = new ArrayList<>(spawns.subList(spawnIdx, spawnEnd));
            List<EntityMovementUpdate> updateChunk = new ArrayList<>(updates.subList(updateIdx, updateEnd));
            List<Long> despawnChunk = new ArrayList<>(despawns.subList(despawnIdx, despawnEnd));

            for (EntitySpawnRecord spawn : spawnChunk) {
                known.add(spawn.characterId());
            }
            for (Long despawnId : despawnChunk) {
                known.remove(despawnId);
            }

            ZoneStateDeltaMessage chunkMessage = new ZoneStateDeltaMessage(
                    tickNumber, spawnChunk, updateChunk, despawnChunk);
            runOnChannelEventLoop(ctx, () -> {
                if (ctx.channel().isActive()) {
                    ctx.channel().attr(SessionContext.SESSION_ID).set(observer.getSessionId());
                    ctx.channel().attr(SessionContext.CHARACTER_ID).set(observer.getCharacterId());
                    ctx.writeAndFlush(chunkMessage);
                }
            });

            spawnIdx = spawnEnd;
            updateIdx = updateEnd;
            despawnIdx = despawnEnd;
        }
    }
}

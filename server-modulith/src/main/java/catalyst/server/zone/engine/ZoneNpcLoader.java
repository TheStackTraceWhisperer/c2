package catalyst.server.zone.engine;

import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.RayHit;
import catalyst.sim.geometry.Vector3f;
import catalyst.server.config.ZoneServerProperties;
import catalyst.server.entity.NpcRecord;
import catalyst.server.repository.NpcJdbcRepository;
import catalyst.server.zone.collision.ZoneCollisionService;
import catalyst.server.zone.patrol.NpcPatrolSimulation;
import catalyst.server.zone.patrol.ZonePatrolCatalog;
import catalyst.server.zone.spatial.SpatialGrid;
import catalyst.server.zone.state.ZoneEntityState;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Loads and grounds authentic NPC spawns for {@link ZoneSimulationEngine}.
 */
@Slf4j
final class ZoneNpcLoader {

    private static final int NPC_MOVING_NO_GROUND_SNAP_MASK = 0x8000;
    private static final float NPC_FLOOR_RAY_OFFSET_Y = 0.5f;
    private static final float NPC_FLOOR_RAY_MAX_DISTANCE = 5.0f;

    private ZoneNpcLoader() {
    }

    static void loadAuthenticNpcs(
            NpcJdbcRepository npcRepository,
            ZoneServerProperties properties,
            ZoneCollisionService collisionService,
            NpcPatrolSimulation patrolSimulation,
            Map<Long, ZoneEntityState> entities,
            SpatialGrid spatialGrid
    ) {
        if (npcRepository == null) {
            return;
        }
        List<NpcRecord> npcs = npcRepository.findByZoneId(properties.getZoneId());
        int loaded = 0;
        int skipped = 0;
        int seededPatrols = 0;
        for (NpcRecord r : npcs) {
            if (!NpcSpawnFilter.shouldSpawn(r)) {
                skipped++;
                continue;
            }
            ZoneEntityState npcState = ZoneEntityState.createNpc(r);
            npcState.setY(resolveGroundedNpcY(r, properties, collisionService));
            entities.put(npcState.getCharacterId(), npcState);
            spatialGrid.updatePosition(npcState.getCharacterId(), npcState.getX(), npcState.getZ());
            if (properties.isNpcPatrolsEnabled()) {
                Optional<ZonePatrolCatalog.PatrolDefinition> patrolDef = ZonePatrolCatalog.findRoute(r.zoneId(), r.name());
                if (patrolDef.isPresent()) {
                    ZonePatrolCatalog.PatrolDefinition def = patrolDef.get();
                    patrolSimulation.registerPatrol(npcState.getCharacterId(), def.route(), def.moveSpeed());
                    seededPatrols++;
                }
            }
            loaded++;
        }
        log.info(
                "[ZONE-ENGINE] Spawned {} authentic LandSandBoat NPCs into Zone #{} (filtered/skipped {}, seededPatrols={})",
                loaded,
                properties.getZoneId(),
                skipped,
                seededPatrols);
    }

    private static float resolveGroundedNpcY(
            NpcRecord record,
            ZoneServerProperties properties,
            ZoneCollisionService collisionService
    ) {
        if (record == null) {
            return 0.0f;
        }
        if (collisionService == null
                || !properties.isCollisionEnabled()
                || (record.moving() & NPC_MOVING_NO_GROUND_SNAP_MASK) != 0) {
            return record.posY();
        }
        Optional<CollisionMap> mapOpt = collisionService.getCollisionMap(record.zoneId());
        if (mapOpt.isEmpty()) {
            return record.posY();
        }
        Optional<RayHit> hit = mapOpt.get().raycastFloor(
                new Vector3f(record.posX(), record.posY(), record.posZ()),
                NPC_FLOOR_RAY_OFFSET_Y,
                NPC_FLOOR_RAY_MAX_DISTANCE,
                true);
        return hit.map(h -> h.point().y()).filter(Float::isFinite).orElse(record.posY());
    }
}

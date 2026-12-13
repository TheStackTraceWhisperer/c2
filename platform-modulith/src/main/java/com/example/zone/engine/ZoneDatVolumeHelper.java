package com.example.zone.engine;

import com.example.asset.collision.DynamicCollisionRegistry;
import com.example.asset.interaction.ZoneInteraction;
import com.example.asset.interaction.ZoneVolumeCatalog;
import com.example.config.ZoneServerProperties;
import com.example.server.entity.ZoneLineRecord;
import com.example.zone.ZoneDatLoader;
import com.example.zone.collision.ZoneCollisionService;
import com.example.zone.dto.EntityMovementUpdate;
import com.example.zone.dto.EntitySpawnRecord;
import com.example.zone.spatial.FastMath3D;
import com.example.zone.spatial.ZoneTriggerTracker;
import com.example.zone.state.ZoneEntityState;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Helper for loading zone DAT interaction volumes (zonelines, doors, lifts, sub-area triggers),
 * tracking trigger enter/leave events, and building AoI DTOs for {@link ZoneSimulationEngine}.
 */
@Slf4j
final class ZoneDatVolumeHelper {

    private ZoneDatVolumeHelper() {
    }

    static void loadZoneVolumes(
            ZoneServerProperties properties,
            ZoneCollisionService collisionService,
            List<ZoneLineRecord> cachedZoneLines,
            ZoneTriggerTracker triggerTracker
    ) {
        byte[] zoneBytes = ZoneDatLoader.loadZoneDatBytes(properties.getZoneId(), properties);
        if (zoneBytes == null) {
            return;
        }
        ZoneVolumeCatalog catalog = ZoneVolumeCatalog.parse(zoneBytes);
        int sourceZoneId = properties.getZoneId();

        if (cachedZoneLines.isEmpty()) {
            appendDatZoneLines(catalog.zoneLines(), sourceZoneId, cachedZoneLines);
        }

        DynamicCollisionRegistry registry = collisionService.getOrCreateDynamicRegistry(sourceZoneId);
        registry.registerInteractions(catalog.doors());
        registry.registerInteractions(catalog.lifts());
        triggerTracker.registerSubAreaTriggers(catalog);

        log.info("[ZONE-ENGINE] Loaded DAT volumes for Zone #{}: {} zonelines, {} doors, {} lifts, {} sub-areas",
                sourceZoneId, cachedZoneLines.size(), catalog.doors().size(),
                catalog.lifts().size(), catalog.subAreaTriggers().size());
    }

    private static void appendDatZoneLines(
            List<ZoneInteraction> zoneLines,
            int sourceZoneId,
            List<ZoneLineRecord> cachedZoneLines
    ) {
        int idx = 1;
        for (ZoneInteraction zi : zoneLines) {
            if (!zi.isZoneLine() || zi.isMogHouse()) {
                continue;
            }
            Integer resolvedTarget = zi.getTargetZoneId();
            if (resolvedTarget == null || resolvedTarget <= 0 || resolvedTarget == sourceZoneId) {
                continue;
            }
            float halfX = Math.max(0.5f, Math.abs(zi.getSize().x()) / 2.0f);
            float halfY = Math.max(1.0f, Math.abs(zi.getSize().y()) / 2.0f);
            float halfZ = Math.max(0.5f, Math.abs(zi.getSize().z()) / 2.0f);
            float yaw = (float) -Math.toDegrees(zi.getOrientation().y());

            cachedZoneLines.add(new ZoneLineRecord(
                    idx++,
                    sourceZoneId,
                    resolvedTarget,
                    zi.getSourceId() + "->" + zi.getDestId(),
                    "DISCRETE",
                    zi.getPosition().x(), zi.getPosition().y(), zi.getPosition().z(),
                    halfX, halfY, halfZ,
                    yaw,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f,
                    1000,
                    0.5f
            ));
        }
    }

    static void updateTriggers(ZoneTriggerTracker tracker, long charId, float x, float y, float z) {
        List<ZoneTriggerTracker.TriggerEvent> events = tracker.updateEntity(charId, x, y, z);
        for (ZoneTriggerTracker.TriggerEvent event : events) {
            log.debug("[ZONE-TRIGGER] Char #{} {} volume {} (param={})",
                    charId, event.type(), event.volume().id(), event.volume().param());
        }
    }

    static float[] computeSafeReturnPosition(float startX, float startY, float startZ, ZoneLineRecord line) {
        boolean startInsideObb = FastMath3D.lineSegmentIntersectsObb(
                startX, startY, startZ,
                startX, startY, startZ,
                line.centerX(), line.centerY(), line.centerZ(),
                line.extentX(), line.extentY(), line.extentZ(),
                line.rotationYaw());
        if (!startInsideObb) {
            return new float[]{startX, startY, startZ};
        }
        float dx = startX - line.centerX();
        float dz = startZ - line.centerZ();
        float len = (float) Math.hypot(dx, dz);
        float dirX;
        float dirZ;
        if (len > 1e-4f) {
            dirX = dx / len;
            dirZ = dz / len;
        } else {
            double rad = Math.toRadians(line.rotationYaw());
            dirX = (float) Math.sin(rad);
            dirZ = (float) Math.cos(rad);
        }
        float pushDist = (float) Math.hypot(line.extentX(), line.extentZ()) + 1.5f;
        return new float[]{
                line.centerX() + dirX * pushDist,
                startY,
                line.centerZ() + dirZ * pushDist
        };
    }

    static EntitySpawnRecord toSpawnRecord(ZoneEntityState neighbor) {
        return new EntitySpawnRecord(
                neighbor.getCharacterId(),
                neighbor.getName(),
                neighbor.getMainJobId(),
                neighbor.getSubJobId(),
                neighbor.getLevel(),
                neighbor.getX(), neighbor.getY(), neighbor.getZ(),
                neighbor.getVx(), neighbor.getVy(), neighbor.getVz(),
                neighbor.getYaw(), neighbor.getPitch(),
                neighbor.toActorAppearance());
    }

    static EntityMovementUpdate toMovementUpdate(ZoneEntityState neighbor) {
        return new EntityMovementUpdate(
                neighbor.getCharacterId(),
                neighbor.getX(), neighbor.getY(), neighbor.getZ(),
                neighbor.getVx(), neighbor.getVy(), neighbor.getVz(),
                neighbor.getYaw(), neighbor.getPitch(),
                neighbor.getMoveFlags());
    }

    static boolean isFinite(com.example.zone.dto.PlayerMovementRequest req) {
        return Float.isFinite(req.x()) && Float.isFinite(req.y()) && Float.isFinite(req.z())
                && Float.isFinite(req.vx()) && Float.isFinite(req.vy()) && Float.isFinite(req.vz())
                && Float.isFinite(req.yaw()) && Float.isFinite(req.pitch());
    }

    static void flushDirtyEntitiesAsync(
            java.util.Collection<ZoneEntityState> entities,
            PendingTransferTracker transferTracker,
            com.example.server.concurrent.VirtualThreadTaskDispatcher dispatcher,
            com.example.server.repository.CharacterRepository characterRepository
    ) {
        java.util.List<com.example.server.entity.CharacterStateSnapshot> dirtySnapshots = new java.util.ArrayList<>();
        for (ZoneEntityState state : entities) {
            if (state.isNpc() || transferTracker.hasPendingTransfer(state.getCharacterId())) {
                continue;
            }
            if (state.isDirty()) {
                state.setDirty(false);
                dirtySnapshots.add(new com.example.server.entity.CharacterStateSnapshot(
                        state.getCharacterId(),
                        state.getZoneId(),
                        state.getX(), state.getY(), state.getZ(),
                        state.getYaw(), state.getPitch()
                ));
            }
        }
        if (!dirtySnapshots.isEmpty()) {
            dispatcher.dispatch(() -> characterRepository.flushStateBatch(dirtySnapshots));
        }
    }

    static boolean resetEntityForZoneOrTick(
            ZoneEntityState state,
            com.example.zone.dto.PlayerMovementRequest req,
            long tickNumber,
            int currentZoneId
    ) {
        boolean zoneChanged = state.getZoneId() != currentZoneId;
        if (zoneChanged) {
            state.setZoneId(currentZoneId);
            state.setX(req.x());
            state.setY(req.y());
            state.setZ(req.z());
            state.getKnownEntities().clear();
            state.setDisplacementTick(tickNumber);
            state.setTickDisplacement(0.0);
        } else if (state.getDisplacementTick() != tickNumber) {
            state.setDisplacementTick(tickNumber);
            state.setTickDisplacement(0.0);
        }
        return zoneChanged;
    }
}

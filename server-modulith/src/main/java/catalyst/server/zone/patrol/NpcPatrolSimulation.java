package catalyst.server.zone.patrol;

import catalyst.server.zone.collision.ZoneCollisionService;
import catalyst.server.zone.spatial.SpatialGrid;
import catalyst.server.zone.state.ZoneEntityState;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authoritative 20 Hz simulation subsystem advancing autonomous NPC patrols,
 * executing collision-clamped waypoint navigation, facing calculation,
 * and spatial grid indexing for delta broadcast streaming.
 */
@Slf4j
@Singleton
public class NpcPatrolSimulation {

    public static final float ARRIVAL_DISTANCE = 0.5f; // 0.5 meters arrival threshold

    private final Map<Long, NpcPatrolAgent> agents = new ConcurrentHashMap<>();

    public void registerPatrol(long npcId, NpcPatrolRoute route, float moveSpeed) {
        agents.put(npcId, new NpcPatrolAgent(npcId, route, moveSpeed));
    }

    public void removePatrol(long npcId) {
        agents.remove(npcId);
    }

    public NpcPatrolAgent getAgent(long npcId) {
        return agents.get(npcId);
    }

    public void clear() {
        agents.clear();
    }

    /**
     * Advances all active patrol agents by delta time dt, clamping heights to ground
     * collision terrain and updating entity state velocities and spatial grid coordinates.
     */
    public void tick(float dt,
                     long tickNumber,
                     int zoneId,
                     Map<Long, ZoneEntityState> entities,
                     SpatialGrid spatialGrid,
                     ZoneCollisionService collisionService) {
        if (agents.isEmpty()) {
            return;
        }
        for (NpcPatrolAgent agent : agents.values()) {
            if (!agent.isActive()) {
                continue;
            }
            ZoneEntityState entity = entities.get(agent.getNpcId());
            if (entity != null) {
                tickAgent(agent, entity, dt, tickNumber, zoneId, spatialGrid, collisionService);
            }
        }
    }

    private static void tickAgent(NpcPatrolAgent agent,
                                  ZoneEntityState entity,
                                  float dt,
                                  long tickNumber,
                                  int zoneId,
                                  SpatialGrid spatialGrid,
                                  ZoneCollisionService collisionService) {
        NpcPatrolRoute route = agent.getRoute();
        if (route == null || route.waypoints().isEmpty()) {
            haltEntityIfMoving(entity, tickNumber);
            return;
        }
        if (agent.getPauseTimer() > 0.0f) {
            agent.decrementPauseTimer(dt);
            haltEntityIfMoving(entity, tickNumber);
            return;
        }

        NpcPatrolWaypoint wp = agent.getCurrentWaypoint();
        float dx = wp.x() - entity.getX();
        float dz = wp.z() - entity.getZ();
        float dist = (float) Math.hypot(dx, dz);
        if (dist <= ARRIVAL_DISTANCE) {
            arriveAtWaypoint(agent, wp, entity, tickNumber);
            return;
        }

        advanceTowardsWaypoint(agent, wp, entity, dx, dz, dist, dt, tickNumber, zoneId, spatialGrid, collisionService);
    }

    private static void arriveAtWaypoint(NpcPatrolAgent agent, NpcPatrolWaypoint wp,
                                         ZoneEntityState entity, long tickNumber) {
        if (wp.dwellTimeSeconds() > 0.0f) {
            agent.setPauseTimer(wp.dwellTimeSeconds());
        }
        agent.advanceWaypoint();
        haltEntityIfMoving(entity, tickNumber);
    }

    private static void haltEntityIfMoving(ZoneEntityState entity, long tickNumber) {
        if (entity.getVx() != 0f || entity.getVy() != 0f || entity.getVz() != 0f || entity.getMoveFlags() != 0) {
            entity.setVx(0f);
            entity.setVy(0f);
            entity.setVz(0f);
            entity.setMoveFlags(0);
            entity.setLastUpdatedTick(tickNumber);
            entity.setNetworkDirty(true);
        }
    }

    private static void advanceTowardsWaypoint(NpcPatrolAgent agent,
                                               NpcPatrolWaypoint wp,
                                               ZoneEntityState entity,
                                               float dx, float dz, float dist,
                                               float dt,
                                               long tickNumber,
                                               int zoneId,
                                               SpatialGrid spatialGrid,
                                               ZoneCollisionService collisionService) {
        float curX = entity.getX();
        float curY = entity.getY();
        float curZ = entity.getZ();
        float dirX = dx / dist;
        float dirZ = dz / dist;
        float step = Math.min(dist, agent.getMoveSpeed() * dt);

        float nextX = curX + dirX * step;
        float nextZ = curZ + dirZ * step;
        float fraction = (dist > 1e-6f) ? Math.min(1.0f, step / dist) : 1.0f;
        float nextY = curY + (wp.y() - curY) * fraction;
        float yawDeg = ((float) Math.toDegrees(Math.atan2(dirX, dirZ)) + 360.0f) % 360.0f;

        boolean wallBlocked = false;
        if (collisionService != null && collisionService.hasCollision(zoneId)) {
            ZoneCollisionService.MovementValidationResult res =
                    collisionService.validateAndClamp(zoneId, curX, curY, curZ, nextX, nextY, nextZ);
            nextX = res.x();
            nextY = res.y();
            nextZ = res.z();
            wallBlocked = res.reconciled() && "WALL_BLOCKED".equals(res.reason());
        }

        float vx = wallBlocked ? 0f : dirX * agent.getMoveSpeed();
        float vy = (!wallBlocked && dt > 0.0f) ? (nextY - curY) / dt : 0f;
        float vz = wallBlocked ? 0f : dirZ * agent.getMoveSpeed();
        int moveFlags = wallBlocked ? 0 : 1;

        applyMovedState(entity, nextX, nextY, nextZ, vx, vy, vz, yawDeg, moveFlags, tickNumber);
        spatialGrid.updatePosition(agent.getNpcId(), nextX, nextZ);
    }

    private static void applyMovedState(ZoneEntityState entity,
                                        float nextX, float nextY, float nextZ,
                                        float vx, float vy, float vz,
                                        float yawDeg, int moveFlags, long tickNumber) {
        boolean changed = Float.compare(entity.getX(), nextX) != 0
                || Float.compare(entity.getY(), nextY) != 0
                || Float.compare(entity.getZ(), nextZ) != 0
                || Float.compare(entity.getVx(), vx) != 0
                || Float.compare(entity.getVy(), vy) != 0
                || Float.compare(entity.getVz(), vz) != 0
                || Float.compare(entity.getYaw(), yawDeg) != 0
                || entity.getMoveFlags() != moveFlags;

        entity.setX(nextX);
        entity.setY(nextY);
        entity.setZ(nextZ);
        entity.setVx(vx);
        entity.setVy(vy);
        entity.setVz(vz);
        entity.setYaw(yawDeg);
        entity.setMoveFlags(moveFlags);
        entity.setLastUpdatedTick(tickNumber);
        if (changed) {
            entity.setNetworkDirty(true);
        }
    }
}

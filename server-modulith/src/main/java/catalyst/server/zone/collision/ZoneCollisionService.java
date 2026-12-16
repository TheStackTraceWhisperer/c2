package catalyst.server.zone.collision;

import catalyst.dat.io.ByteReader;
import catalyst.dat.model.RawCollisionObject;
import catalyst.dat.model.RawCollisionObjectGroup;
import catalyst.dat.model.RawCollisionTransform;
import catalyst.dat.model.RawCollisionTriangle;
import catalyst.dat.model.ZoneCollisionData;
import catalyst.dat.parser.ZoneDefParser;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.CollisionMapBuilder;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.collision.DynamicCollisionRegistry;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.movement.SweepMoveResult;
import catalyst.sim.movement.SweptSphereMover;
import catalyst.sim.geometry.Vector3f;
import catalyst.domain.character.MovementFlags;
import catalyst.server.config.ZoneServerProperties;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

/**
 * Authoritative 3D collision detection and movement reconciliation service.
 * Loads and caches spatial collision maps for game zones, performing server-side
 * raycasting, ground clamping, slope/step validation, and obstacle penetration prevention.
 */
@Slf4j
@Singleton
public class ZoneCollisionService {

    /** Default downward floor raycast range (meters), covering 10m-80m+ drops and high spawns. */
    public static final float DEFAULT_FLOOR_RAY_MAX_DISTANCE = 256.0f;
    public static final float WAIST_HEIGHT_OFFSET = 0.8f;
    public static final float WALL_PULLBACK_MARGIN = 0.1f;
    /** Maximum single-call downward free-fall step matching terminal velocity (55 m/s * 0.1s 2-tick tolerance). */
    public static final float MAX_TERMINAL_FALL_STEP = 5.5f;

    private final ZoneServerProperties properties;
    private final IntFunction<Optional<CollisionMap>> mapLoader;
    private final Map<Integer, CollisionMap> collisionMaps = new ConcurrentHashMap<>();
    private final Map<Integer, DynamicCollisionRegistry> dynamicRegistries = new ConcurrentHashMap<>();

    @Inject
    public ZoneCollisionService(ZoneServerProperties properties) {
        this(properties, zoneId -> loadFromDat(zoneId, properties));
    }

    public ZoneCollisionService(ZoneServerProperties properties, IntFunction<Optional<CollisionMap>> mapLoader) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.mapLoader = Objects.requireNonNull(mapLoader, "mapLoader must not be null");
    }

    public record MovementValidationResult(
            float x, float y, float z,
            boolean reconciled,
            String reason
    ) {}

    @PostConstruct
    public void init() {
        if (!properties.isCollisionEnabled()) {
            log.info("[ZONE-COLLISION] Collision validation disabled via configuration");
            return;
        }
        int zoneId = properties.getZoneId();
        loadZoneCollision(zoneId).ifPresentOrElse(
                map -> log.info("[ZONE-COLLISION] Loaded authoritative collision mesh for zone #{} ({} blocks wide)",
                        zoneId, map.numBlocksWide()),
                () -> log.warn("[ZONE-COLLISION] No collision map found for authoritative zone #{} — running unconstrained",
                        zoneId)
        );
    }

    public boolean hasCollision(int zoneId) {
        return collisionMaps.containsKey(zoneId);
    }

    public Optional<CollisionMap> getCollisionMap(int zoneId) {
        return Optional.ofNullable(collisionMaps.get(zoneId));
    }

    public DynamicCollisionRegistry getOrCreateDynamicRegistry(int zoneId) {
        return dynamicRegistries.computeIfAbsent(zoneId, id -> new DynamicCollisionRegistry());
    }

    public Optional<CollisionMap> loadZoneCollision(int zoneId) {
        if (collisionMaps.containsKey(zoneId)) {
            return Optional.of(collisionMaps.get(zoneId));
        }

        Optional<CollisionMap> mapOpt = mapLoader.apply(zoneId);
        mapOpt.ifPresent(map -> collisionMaps.put(zoneId, map));
        return mapOpt;
    }

    private static Optional<CollisionMap> loadFromDat(int zoneId, ZoneServerProperties properties) {
        byte[] datBytes = ZoneDatLoader.loadZoneDatBytes(zoneId, properties);
        if (datBytes == null || datBytes.length == 0) {
            return Optional.empty();
        }

        try {
            return ZoneDefParser.parseFromDat(new ByteReader(datBytes))
                    .map(ZoneCollisionService::toCollisionMap);
        } catch (Exception e) {
            log.error("[ZONE-COLLISION] Failed to parse collision geometry for zone #{}", zoneId, e);
            return Optional.empty();
        }
    }

    static CollisionMap toCollisionMap(ZoneCollisionData data) {
        RawCollisionObjectGroup[][] rawGrid = data.grid();
        CollisionMapBuilder builder = new CollisionMapBuilder(
                data.numBlocksWide(), data.numBlocksLong(),
                data.blockWidth(), data.blockLength(),
                data.subBlocksX(), data.subBlocksZ());
        for (int z = 0; rawGrid != null && z < rawGrid.length && z < builder.rows(); z++) {
            RawCollisionObjectGroup[] row = rawGrid[z];
            for (int x = 0; row != null && x < row.length && x < builder.cols(); x++) {
                RawCollisionObjectGroup group = row[x];
                if (group == null) {
                    continue;
                }
                List<catalyst.sim.collision.CollisionObject> mapped = group.collisionObjects().stream()
                        .map(obj -> toCollisionObject(builder, obj))
                        .toList();
                builder.setCell(z, x, group.fileOffset(), mapped);
            }
        }
        return builder.build();
    }

    private static catalyst.sim.collision.CollisionObject toCollisionObject(
            CollisionMapBuilder builder, RawCollisionObject obj) {
        RawCollisionTransform xf = obj.transform();
        return builder.internObject(
                obj.fileOffset(),
                obj.mesh().fileOffset(),
                () -> obj.mesh().triangles().stream().map(ZoneCollisionService::toTriangle).toList(),
                xf.fileOffset(),
                () -> CollisionTransform.ofRaw(
                        xf.fileOffset(), xf.toWorldSpace16(), xf.toCollisionSpace16(),
                        xf.mapId(), xf.miscFlags(), xf.subAreaLinkId(), xf.lightIndicesPacked(),
                        xf.environmentId(), xf.yMin(), xf.yMax()));
    }

    private static CollisionTriangle toTriangle(RawCollisionTriangle t) {
        return CollisionTriangle.ofRaw(
                t.v0x(), t.v0y(), t.v0z(), t.v1x(), t.v1y(), t.v1z(), t.v2x(), t.v2y(), t.v2z(),
                t.nx(), t.ny(), t.nz(), t.triFlags(), t.terrainIndex());
    }

    /**
     * Finds the grounded floor Y beneath {@code (x, y, z)} in this service's configured zone
     * by casting downward from {@code y - maxStepHeight} up to {@value #DEFAULT_FLOOR_RAY_MAX_DISTANCE} meters
     * in native FFXI coordinates ({@code -Y = Up, +Y = Down}).
     */
    public Optional<Float> findGroundedFloorY(float x, float y, float z) {
        return findGroundedFloorY(properties.getZoneId(), x, y, z);
    }

    /**
     * Finds the grounded floor Y beneath {@code (x, y, z)} in the specified zone
     * by casting downward from {@code y - maxStepHeight} up to {@value #DEFAULT_FLOOR_RAY_MAX_DISTANCE} meters
     * in native FFXI coordinates ({@code -Y = Up, +Y = Down}).
     */
    public Optional<Float> findGroundedFloorY(int zoneId, float x, float y, float z) {
        if (!properties.isCollisionEnabled()) {
            return Optional.empty();
        }
        CollisionMap map = collisionMaps.get(zoneId);
        if (map == null || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            return Optional.empty();
        }
        return map.raycastFloor(
                new Vector3f(x, y, z),
                properties.getMaxStepHeight(),
                DEFAULT_FLOOR_RAY_MAX_DISTANCE,
                true
        ).map(hit -> hit.point().y()).filter(Float::isFinite);
    }

    public MovementValidationResult validateAndClamp(
            int zoneId,
            float startX, float startY, float startZ,
            float targetX, float targetY, float targetZ
    ) {
        return validateAndClamp(zoneId, startX, startY, startZ, targetX, targetY, targetZ, MovementFlags.IDLE);
    }

    public MovementValidationResult validateAndClamp(
            int zoneId,
            float startX, float startY, float startZ,
            float targetX, float targetY, float targetZ,
            int moveFlags
    ) {
        if (!properties.isCollisionEnabled()) {
            return new MovementValidationResult(targetX, targetY, targetZ, false, null);
        }

        CollisionMap map = collisionMaps.get(zoneId);
        if (map == null) {
            return new MovementValidationResult(targetX, targetY, targetZ, false, null);
        }

        DynamicCollisionRegistry registry = dynamicRegistries.get(zoneId);
        float finalX = targetX;
        float finalZ = targetZ;
        boolean wallReconciled = false;
        String wallReason = null;

        float horizDx = targetX - startX;
        float horizDz = targetZ - startZ;
        if (horizDx * horizDx + horizDz * horizDz > 1e-10f) {
            SweptSphereMover mover = new SweptSphereMover(map, registry);
            SweepMoveResult sweep = mover.sweepHorizontal(
                    new Vector3f(startX, startY, startZ),
                    new Vector3f(targetX, targetY, targetZ)
            );
            finalX = sweep.position().x();
            finalZ = sweep.position().z();
            double delta = Math.hypot(finalX - targetX, finalZ - targetZ);
            if ((sweep.hitWall() || sweep.rolledBack()) && delta > 1e-3f) {
                wallReconciled = true;
                wallReason = "WALL_BLOCKED";
            }
        }

        return ZoneVerticalClamp.clampVertical(
                map,
                registry,
                startX, startY, startZ,
                finalX, targetY, finalZ,
                moveFlags,
                properties.getMaxStepHeight(),
                properties.getMaxJumpHeight(),
                wallReconciled,
                wallReason
        );
    }
}

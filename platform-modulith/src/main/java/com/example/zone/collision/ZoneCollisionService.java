package com.example.zone.collision;

import com.example.asset.collision.CollisionMap;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.asset.parser.ZoneDefParser;
import com.example.asset.reader.DatByteReader;
import com.example.common.protocol.MovementFlags;
import com.example.config.ZoneServerProperties;
import com.example.zone.ZoneDatLoader;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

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
    private static final float GROUNDED_PENETRATION_TOLERANCE = 0.15f;
    private static final float AIRBORNE_PENETRATION_EPSILON = 1.0e-4f;
    private static final float AIRBORNE_RAY_HEIGHT_OFFSET = 0.15f;
    /** Maximum single-call downward free-fall step matching terminal velocity (55 m/s * 0.1s 2-tick tolerance). */
    public static final float MAX_TERMINAL_FALL_STEP = 5.5f;

    private final ZoneServerProperties properties;
    private final IntFunction<Optional<CollisionMap>> mapLoader;
    private final Map<Integer, CollisionMap> collisionMaps = new ConcurrentHashMap<>();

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
            DatByteReader reader = new DatByteReader(datBytes);
            return ZoneDefParser.parseFromDat(reader);
        } catch (Exception e) {
            log.error("[ZONE-COLLISION] Failed to parse collision geometry for zone #{}", zoneId, e);
            return Optional.empty();
        }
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

        float maxStep = properties.getMaxStepHeight();
        float maxJump = properties.getMaxJumpHeight();
        boolean airborne = (moveFlags & (MovementFlags.JUMP | MovementFlags.FALLING)) != 0;
        boolean reconciled = false;
        String reason = null;

        float finalX = targetX;
        float finalY = targetY;
        float finalZ = targetZ;

        // 1. Sloped Wall / Barrier Segment Check at waist height (startY -> targetY) - WAIST_HEIGHT_OFFSET
        float horizDx = targetX - startX;
        float horizDz = targetZ - startZ;
        float horizDeltaSq = horizDx * horizDx + horizDz * horizDz;
        if (horizDeltaSq > 1e-10f) {
            Vector3f segStart = new Vector3f(startX, startY - WAIST_HEIGHT_OFFSET, startZ);
            Vector3f segEnd = new Vector3f(targetX, targetY - WAIST_HEIGHT_OFFSET, targetZ);
            Optional<RayHit> wallHit = map.raycastSegment(segStart, segEnd, true);

            if (wallHit.isPresent()) {
                RayHit hit = wallHit.get();
                float horizLen = (float) Math.sqrt(horizDeltaSq);
                float pullX = (horizDx / horizLen) * WALL_PULLBACK_MARGIN;
                float pullZ = (horizDz / horizLen) * WALL_PULLBACK_MARGIN;
                finalX = hit.point().x() - pullX;
                finalZ = hit.point().z() - pullZ;
                reconciled = true;
                reason = "WALL_BLOCKED";
            }
        }

        // 2. Downward Ground Raycast at candidate (X, Z) from highest point (min Y in -Y=Up)
        // Use maxStep (1.2f) when grounded to prevent grabbing overhead bridges/overpasses,
        // and a small surface margin when airborne so jumping under a bridge never snaps onto it.
        float castStartY = Math.min(startY, targetY);
        float rayHeightOffset = airborne ? AIRBORNE_RAY_HEIGHT_OFFSET : maxStep;
        Vector3f queryPos = new Vector3f(finalX, castStartY, finalZ);
        Optional<RayHit> floorHit = map.raycastFloor(queryPos, rayHeightOffset, DEFAULT_FLOOR_RAY_MAX_DISTANCE, true);

        if (floorHit.isPresent()) {
            float floorY = floorHit.get().point().y();
            float heightAboveFloor = floorY - finalY;
            float startHeightAboveFloor = floorY - startY;

            if (heightAboveFloor < 0.0f) {
                // Any penetration below floor (+Y in native FFXI) always clamps to floorY (eliminating airborne blind spot)
                finalY = floorY;
                if ((airborne && heightAboveFloor < -AIRBORNE_PENETRATION_EPSILON)
                        || heightAboveFloor < -GROUNDED_PENETRATION_TOLERANCE) {
                    reconciled = true;
                    reason = "FLOOR_PENETRATION";
                }
            } else if (!airborne) {
                // Grounded entities always stay on the floor; eliminate the (maxStep, maxJump] floating dead zone
                finalY = floorY;
                if (heightAboveFloor > maxStep) {
                    reconciled = true;
                    reason = (heightAboveFloor > maxJump) ? "EXCEEDED_MAX_JUMP_HEIGHT" : "FLOATING_CLAMP";
                }
            } else {
                // Airborne (JUMP or FALLING): distinguish upward gain (fly/jump cap) from downward free-fall
                if (finalY < startY) {
                    if (heightAboveFloor > maxJump) {
                        finalY = (startHeightAboveFloor <= maxJump) ? (floorY - maxJump) : startY;
                        reconciled = true;
                        reason = "EXCEEDED_MAX_JUMP_HEIGHT";
                    }
                } else if (finalY > startY) {
                    float downwardDrop = finalY - startY;
                    if (downwardDrop > MAX_TERMINAL_FALL_STEP) {
                        finalY = startY + MAX_TERMINAL_FALL_STEP;
                        reconciled = true;
                        reason = "EXCEEDED_TERMINAL_FALL_VELOCITY";
                    }
                } else if (heightAboveFloor > maxJump && (moveFlags & MovementFlags.FALLING) == 0) {
                    finalY = (startHeightAboveFloor <= maxJump) ? (floorY - maxJump) : startY;
                    reconciled = true;
                    reason = "EXCEEDED_MAX_JUMP_HEIGHT";
                }
            }
        }

        return new MovementValidationResult(finalX, finalY, finalZ, reconciled, reason);
    }
}

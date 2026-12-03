package com.example.world;

import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.repository.ZoneLineJdbcRepository;
import io.micronaut.core.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves destination spawn coordinates for zone transfers using zone-line definitions,
 * character current/home-point positions, and pre-cached per-zone safe defaults.
 */
@Slf4j
public class SpawnCoordinateResolver {

  public record SpawnTarget(float x, float y, float z, float yaw, float pitch) {}

  @Nullable
  private final ZoneLineJdbcRepository zoneLineRepository;
  private final Map<Integer, SpawnTarget> targetZoneDefaultSpawns = new ConcurrentHashMap<>();

  public SpawnCoordinateResolver(@Nullable ZoneLineJdbcRepository zoneLineRepository) {
    this.zoneLineRepository = zoneLineRepository;
  }

  /**
   * Pre-caches default safe landing coordinates per target zone from {@code game.zone_lines}.
   */
  public void loadTargetZoneDefaultSpawns() {
    targetZoneDefaultSpawns.clear();
    if (zoneLineRepository == null) {
      return;
    }
    try {
      for (ZoneLineRecord line : zoneLineRepository.findAll()) {
        targetZoneDefaultSpawns.putIfAbsent(
            line.targetZoneId(),
            new SpawnTarget(line.destX(), line.destY(), line.destZ(), line.destYaw(), line.destPitch())
        );
      }
      log.info("[WORLD-SERVER] Cached default safe spawns for {} target zones from game.zone_lines",
          targetZoneDefaultSpawns.size());
    } catch (Exception e) {
      log.warn("[WORLD-SERVER] Could not pre-cache target zone spawns: {}", e.getMessage());
    }
  }

  /**
   * Resolves destination coordinates for a character moving from {@code sourceZoneId} to
   * {@code targetZoneId}, falling back through zone line -> character position -> home-point -> cached default -> origin.
   */
  public SpawnTarget resolve(Optional<CharacterRecord> charOpt, int sourceZoneId, int targetZoneId) {
    if (zoneLineRepository != null && sourceZoneId > 0) {
      Optional<ZoneLineRecord> matchingLine = zoneLineRepository.findBySourceZoneId(sourceZoneId).stream()
          .filter(line -> line.targetZoneId() == targetZoneId)
          .findFirst();
      if (matchingLine.isPresent()) {
        ZoneLineRecord line = matchingLine.get();
        return new SpawnTarget(line.destX(), line.destY(), line.destZ(), line.destYaw(), line.destPitch());
      }
    }

    if (charOpt.isPresent()) {
      CharacterRecord c = charOpt.get();
      if (c.zoneId() == targetZoneId) {
        return new SpawnTarget(c.posX(), c.posY(), c.posZ(), c.rotYaw(), c.rotPitch());
      }
      if (c.hpZoneId() == targetZoneId) {
        return new SpawnTarget(c.hpPosX(), c.hpPosY(), c.hpPosZ(), 0.0f, 0.0f);
      }
    }

    SpawnTarget safeDefault = targetZoneDefaultSpawns.get(targetZoneId);
    if (safeDefault != null) {
      return safeDefault;
    }

    return new SpawnTarget(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
  }

  public Optional<SpawnTarget> getDefaultSpawn(int targetZoneId) {
    return Optional.ofNullable(targetZoneDefaultSpawns.get(targetZoneId));
  }
}

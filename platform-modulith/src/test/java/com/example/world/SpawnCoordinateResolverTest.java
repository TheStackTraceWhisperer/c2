package com.example.world;

import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.repository.ZoneLineJdbcRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SpawnCoordinateResolverTest {

  private static ZoneLineJdbcRepository stubRepository(
      List<ZoneLineRecord> allLines,
      Map<Integer, List<ZoneLineRecord>> bySource) {
    return (ZoneLineJdbcRepository) Proxy.newProxyInstance(
        ZoneLineJdbcRepository.class.getClassLoader(),
        new Class<?>[]{ZoneLineJdbcRepository.class},
        (proxy, method, args) -> switch (method.getName()) {
          case "findAll" -> allLines;
          case "findBySourceZoneId" -> bySource.getOrDefault((Integer) args[0], List.of());
          default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
        }
    );
  }

  private static ZoneLineRecord zoneLine(int id, int srcZone, int dstZone, float destX, float destY, float destZ, float destYaw, float destPitch) {
    return new ZoneLineRecord(
        id, srcZone, dstZone, "zl-" + srcZone + "-" + dstZone, "DISCRETE",
        0f, 0f, 0f, 1f, 1f, 1f, 0f,
        destX, destY, destZ, destYaw, destPitch,
        0f, 0f, 0f, 1000, 0.5f
    );
  }

  private static CharacterRecord character(int zoneId, float x, float y, float z, float yaw, float pitch, int hpZoneId, float hpX, float hpY, float hpZ) {
    return new CharacterRecord(
        1L, 1001L, 1, "Tester", (short) 1, (short) 0, (short) 1,
        (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
        zoneId, x, y, z, yaw, pitch,
        hpZoneId, hpX, hpY, hpZ, Instant.EPOCH
    );
  }

  @Test
  @DisplayName("Resolves coordinates in priority order: zone-line -> character pos -> home-point -> cached default -> origin")
  void testResolvePriorityOrder() {
    ZoneLineRecord line230To231 = zoneLine(1, 230, 231, 10f, -1f, -20f, 90f, 5f);
    ZoneLineRecord line102To234 = zoneLine(2, 102, 234, 50f, -2f, 60f, 180f, 0f);
    ZoneLineJdbcRepository repo = stubRepository(
        List.of(line230To231, line102To234),
        Map.of(230, List.of(line230To231))
    );

    SpawnCoordinateResolver resolver = new SpawnCoordinateResolver(repo);
    resolver.loadTargetZoneDefaultSpawns();

    CharacterRecord hero = character(231, 1f, 2f, 3f, 45f, 10f, 234, 77f, -3f, 88f);

    // 1. Direct zone line 230 -> 231 beats character's current zone position
    SpawnCoordinateResolver.SpawnTarget viaLine = resolver.resolve(Optional.of(hero), 230, 231);
    assertThat(viaLine).isEqualTo(new SpawnCoordinateResolver.SpawnTarget(10f, -1f, -20f, 90f, 5f));

    // 2. No direct zone line from 100 -> 231; falls back to character's current position in 231
    SpawnCoordinateResolver.SpawnTarget viaCharPos = resolver.resolve(Optional.of(hero), 100, 231);
    assertThat(viaCharPos).isEqualTo(new SpawnCoordinateResolver.SpawnTarget(1f, 2f, 3f, 45f, 10f));

    // 3. Home-point fallback when target matches hpZoneId
    SpawnCoordinateResolver.SpawnTarget viaHomePoint = resolver.resolve(Optional.of(hero), 100, 234);
    assertThat(viaHomePoint).isEqualTo(new SpawnCoordinateResolver.SpawnTarget(77f, -3f, 88f, 0f, 0f));

    // 4. Cached default spawn when character has neither zone nor home-point in 234
    CharacterRecord elsewhere = character(100, 1f, 2f, 3f, 0f, 0f, 100, 4f, 5f, 6f);
    SpawnCoordinateResolver.SpawnTarget viaDefault = resolver.resolve(Optional.of(elsewhere), 100, 234);
    assertThat(viaDefault).isEqualTo(new SpawnCoordinateResolver.SpawnTarget(50f, -2f, 60f, 180f, 0f));

    // 5. Origin fallback when target zone is completely unknown
    SpawnCoordinateResolver.SpawnTarget viaOrigin = resolver.resolve(Optional.empty(), 100, 999);
    assertThat(viaOrigin).isEqualTo(new SpawnCoordinateResolver.SpawnTarget(0f, 0f, 0f, 0f, 0f));
  }

  @Test
  @DisplayName("Handles null repository and repository exceptions gracefully without throwing")
  void testNullAndFailingRepository() {
    SpawnCoordinateResolver nullRepoResolver = new SpawnCoordinateResolver(null);
    nullRepoResolver.loadTargetZoneDefaultSpawns();
    assertThat(nullRepoResolver.getDefaultSpawn(231)).isEmpty();
    assertThat(nullRepoResolver.resolve(Optional.empty(), 230, 231))
        .isEqualTo(new SpawnCoordinateResolver.SpawnTarget(0f, 0f, 0f, 0f, 0f));

    ZoneLineJdbcRepository failingRepo = (ZoneLineJdbcRepository) Proxy.newProxyInstance(
        ZoneLineJdbcRepository.class.getClassLoader(),
        new Class<?>[]{ZoneLineJdbcRepository.class},
        (proxy, method, args) -> {
          throw new RuntimeException("db unavailable");
        }
    );
    SpawnCoordinateResolver failingResolver = new SpawnCoordinateResolver(failingRepo);
    failingResolver.loadTargetZoneDefaultSpawns();
    assertThat(failingResolver.getDefaultSpawn(231)).isEmpty();
  }
}

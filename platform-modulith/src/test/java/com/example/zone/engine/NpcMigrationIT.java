package com.example.zone.engine;

import com.example.server.entity.AccountRecord;
import com.example.server.entity.ActiveSessionRecord;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.NpcRecord;
import com.example.server.repository.AccountRepository;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.NpcJdbcRepository;
import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Flyway database migrations (V1..V5) and PostgreSQL JDBC repositories against a real PostgreSQL container.
 */
@Tag("requires-docker")
@Testcontainers
class NpcMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
    .withDatabaseName("mmo_platform")
    .withUsername("postgres")
    .withPassword("postgres");

  @Test
  @DisplayName("Flyway V1..V5 migrations populate valid NPCs, apply V4 grounding/disappear, and execute SQL upserts accurately")
  void testFlywayMigrationsAndJdbcRepositories() {
    try (ApplicationContext ctx = ApplicationContext.run(Map.of(
      "datasources.default.url", POSTGRES.getJdbcUrl(),
      "datasources.default.username", POSTGRES.getUsername(),
      "datasources.default.password", POSTGRES.getPassword(),
      "datasources.default.driver-class-name", "org.postgresql.Driver",
      "flyway.datasources.default.enabled", "true"
    ))) {
      NpcJdbcRepository npcRepo = ctx.getBean(NpcJdbcRepository.class);
      AccountRepository accountRepo = ctx.getBean(AccountRepository.class);
      CharacterRepository charRepo = ctx.getBean(CharacterRepository.class);
      ActiveSessionJdbcRepository sessionRepo = ctx.getBean(ActiveSessionJdbcRepository.class);

      // 1. Validate real V2+V4+V5 NPC migrations in Zone 230 & Zone 245 through NpcJdbcRepository + NpcSpawnFilter
      List<NpcRecord> zone230All = npcRepo.findByZoneId(230);
      List<NpcRecord> zone230Spawned = zone230All.stream().filter(NpcSpawnFilter::shouldSpawn).toList();
      assertThat(zone230All).hasSize(725);
      assertThat(zone230Spawned).hasSize(166);
      assertThat(zone230All).allSatisfy(r -> {
        assertThat(r.moving()).isBetween(0, 65535);
        assertThat((int) ((r.id() >> 12) & 0xFFFL)).isEqualTo(r.zoneId());
      });

      NpcRecord claidie = zone230All.stream().filter(r -> r.id() == 17719370L).findFirst().orElseThrow();
      assertThat(claidie.status()).isEqualTo("disappear");
      assertThat(NpcSpawnFilter.shouldSpawn(claidie)).isFalse();

      NpcRecord raminel = zone230All.stream().filter(r -> r.id() == 17719326L).findFirst().orElseThrow();
      assertThat(raminel.posY()).isEqualTo(2.000f);
      assertThat(NpcSpawnFilter.shouldSpawn(raminel)).isTrue();

      Set<String> zone230Names = zone230Spawned.stream().map(NpcRecord::name).collect(Collectors.toSet());
      assertThat(zone230Names)
        .contains("Ceraule", "Aubejart", "Ephauge", "Machielle", "Corua", "Raminel", "Rolandienne", "Well", "Chocobo")
        .doesNotContain("Claidie", "Valeriano", "Aldo", "blank");

      List<NpcRecord> zone245All = npcRepo.findByZoneId(245);
      List<NpcRecord> zone245Spawned = zone245All.stream().filter(NpcSpawnFilter::shouldSpawn).toList();
      assertThat(zone245All).hasSize(336);
      assertThat(zone245Spawned).hasSize(123);
      assertThat(zone245Spawned).extracting(NpcRecord::name).contains("Aldo", "Chocobo").doesNotContain("blank");

      // 2. Verify real AccountRepository, CharacterRepository, and ActiveSessionJdbcRepository.upsert (ON CONFLICT)
      Instant now = Instant.now();
      AccountRecord savedAcc = accountRepo.save(new AccountRecord(null, "pg_tester", "pg@test.internal", "$argon2id$dummy", "ACTIVE", now, now));
      assertThat(savedAcc.id()).isNotNull();

      CharacterRecord savedChar = charRepo.save(new CharacterRecord(
        savedAcc.id(), 0L, 1, "PgHero", (short) 1, (short) 0, (short) 1, (short) 1, (short) 1, (short) 0,
        (short) 1, (short) 1, (short) 0, (short) 0,
        230, 66f, -1f, -40f, 180f, 0f,
        230, 66f, -1f, -40f, now
      ));
      assertThat(savedChar.characterId()).isPositive();

      sessionRepo.upsert(savedAcc.id(), 9001L, 1, null, now, now);
      sessionRepo.upsert(savedAcc.id(), 9002L, 1, savedChar.characterId(), now, now);
      ActiveSessionRecord active = sessionRepo.findByAccountId(savedAcc.id()).orElseThrow();
      assertThat(active.sessionId()).isEqualTo(9002L);
      assertThat(active.characterId()).isEqualTo(savedChar.characterId());
    }
  }
}

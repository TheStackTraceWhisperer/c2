package com.example.support;

import com.example.server.entity.AccountRecord;
import com.example.server.entity.NpcRecord;
import com.example.server.repository.AccountRepository;
import com.example.server.repository.NpcJdbcRepository;
import io.micronaut.context.ApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Map;

/**
 * Shared PostgreSQL Testcontainers + Micronaut Data JDBC harness for {@code requires-docker} ITs.
 * Fails loud when Docker is unavailable; runs Flyway V1..V5 once per JVM and resets mutable tables between tests.
 */
public final class PostgresTestSupport {

  private static PostgreSQLContainer<?> container;
  private static ApplicationContext context;

  private PostgresTestSupport() {}

  public static synchronized ApplicationContext ctx() {
    if (context == null) {
      container = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("mmo_platform")
        .withUsername("postgres")
        .withPassword("postgres");
      container.start();

      context = ApplicationContext.run(Map.of(
        "datasources.default.url", container.getJdbcUrl(),
        "datasources.default.username", container.getUsername(),
        "datasources.default.password", container.getPassword(),
        "datasources.default.driver-class-name", "org.postgresql.Driver",
        "flyway.datasources.default.enabled", "true"
      ));

      Runtime.getRuntime().addShutdownHook(new Thread(() -> {
        synchronized (PostgresTestSupport.class) {
          if (context != null) {
            try {
              context.close();
            } catch (Exception ignored) {
            }
            context = null;
          }
          if (container != null) {
            try {
              container.stop();
            } catch (Exception ignored) {
            }
            container = null;
          }
        }
      }, "postgres-test-shutdown"));
    }
    return context;
  }

  public static <T> T bean(Class<T> type) {
    return ctx().getBean(type);
  }

  private static Connection openDirectConnection() throws SQLException {
    ctx();
    return DriverManager.getConnection(container.getJdbcUrl(), container.getUsername(), container.getPassword());
  }

  public static void resetMutableTables() {
    try (Connection conn = openDirectConnection(); Statement stmt = conn.createStatement()) {
      stmt.execute("TRUNCATE TABLE player.character_jobs, player.characters, player.active_sessions, player.accounts RESTART IDENTITY CASCADE");
      stmt.execute("SELECT setval('player.accounts_id_seq', 100000000)");
      stmt.execute("SELECT setval('player.characters_id_seq', 100000000)");
      stmt.execute("DELETE FROM game.npc_list WHERE zone_id >= 900");
      stmt.execute("DELETE FROM game.zones WHERE id >= 900");
      stmt.execute("DELETE FROM infra.worlds WHERE id NOT IN (1, 2)");
      stmt.execute("UPDATE infra.worlds SET host = '', port = 9996, status = 'PENDING', max_capacity = 4000 WHERE id IN (1, 2)");
      stmt.execute("DELETE FROM infra.zone_instances WHERE world_id <> 1 OR zone_id NOT IN (230, 231, 234, 235, 238, 239) OR is_static = false");
      stmt.execute("UPDATE infra.zone_instances SET host = '', port = 9997, status = 'PENDING'");
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to reset mutable PostgreSQL tables", e);
    }
  }

  public static AccountRecord seedAccount(String username) {
    Instant now = Instant.now();
    return bean(AccountRepository.class).save(new AccountRecord(
      null, username, username + "@test.internal", "$argon2id$v=19$m=65536,t=3,p=1$dummy$dummy", "ACTIVE", now, now
    ));
  }

  public static AccountRecord seedAccountWithId(long accountId, String username) {
    Instant now = Instant.now();
    return bean(AccountRepository.class).save(new AccountRecord(
      accountId, username, username + "@test.internal", "$argon2id$v=19$m=65536,t=3,p=1$dummy$dummy", "ACTIVE", now, now
    ));
  }

  public static void ensureTestZone(int zoneId) {
    if (zoneId < 900) {
      throw new IllegalArgumentException("Synthetic test zones must use id >= 900 to protect seeded zones: " + zoneId);
    }
    try (Connection conn = openDirectConnection();
         PreparedStatement ps = conn.prepareStatement(
           "INSERT INTO game.zones (id, name, dat_path, is_seamless) VALUES (?, ?, ?, false) ON CONFLICT (id) DO NOTHING"
         )) {
      ps.setInt(1, zoneId);
      ps.setString(2, "Test Zone " + zoneId);
      ps.setString(3, "ROM/99/" + zoneId + ".DAT");
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to ensure synthetic test zone " + zoneId, e);
    }
  }

  public static void saveNpc(NpcRecord npc) {
    bean(NpcJdbcRepository.class).save(npc);
  }
}

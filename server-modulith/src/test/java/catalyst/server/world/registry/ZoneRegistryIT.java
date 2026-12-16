package catalyst.server.world.registry;

import catalyst.data.zoneinstance.ZoneInstanceRecord;
import catalyst.server.protocol.EndpointTarget;
import catalyst.data.zoneinstance.ZoneInstanceJdbcRepository;
import catalyst.server.support.PostgresTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("requires-docker")
class ZoneRegistryIT {

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
  }

  @Test
  @DisplayName("Keys activeZones by ZoneKey(worldId, zoneId) and refreshes cleanly on eviction/miss")
  void testZoneKeyIsolationAndEvictionRefreshOnMiss() {
    ZoneInstanceJdbcRepository repo = PostgresTestSupport.bean(ZoneInstanceJdbcRepository.class);
    ZoneInstanceRecord w1Row = repo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 230).orElseThrow();
    repo.updateEndpoint(w1Row.id(), "10.1.0.230", 9230, "ONLINE");

    repo.save(new ZoneInstanceRecord(0, 2, 230, "DEFAULT", "10.2.0.230", 9230, "ONLINE", true, Instant.now()));

    ZoneRegistry registry = new ZoneRegistry(repo);
    registry.refreshFromDatabase(1);
    registry.refreshFromDatabase(2);

    // Same zoneId 230 in World 1 vs World 2 must return distinct endpoints without collision
    EndpointTarget w1 = registry.getZoneEndpoint(1, 230);
    EndpointTarget w2 = registry.getZoneEndpoint(2, 230);
    assertThat(w1).isEqualTo(new EndpointTarget("10.1.0.230", 9230));
    assertThat(w2).isEqualTo(new EndpointTarget("10.2.0.230", 9230));

    // Update DB endpoint and verify evictZone + cache-miss refresh fetches new endpoint
    repo.updateEndpoint(w1Row.id(), "10.1.0.99", 9999, "ONLINE");
    assertThat(registry.getZoneEndpoint(1, 230)).isEqualTo(new EndpointTarget("10.1.0.230", 9230));

    registry.evictZone(1, 230);
    EndpointTarget refreshed = registry.getZoneEndpoint(1, 230);
    assertThat(refreshed).isEqualTo(new EndpointTarget("10.1.0.99", 9999));

    // World 2 entry remains untouched
    assertThat(registry.getZoneEndpoint(2, 230)).isEqualTo(new EndpointTarget("10.2.0.230", 9230));
  }

  @Test
  @DisplayName("Strict ONLINE check: ignores PENDING, OFFLINE, and blank-host zone instances")
  void testStrictOnlineStatusEnforcement() {
    ZoneInstanceJdbcRepository repo = PostgresTestSupport.bean(ZoneInstanceJdbcRepository.class);
    ZoneInstanceRecord z230 = repo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 230).orElseThrow();
    ZoneInstanceRecord z231 = repo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 231).orElseThrow();
    ZoneInstanceRecord z234 = repo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 234).orElseThrow();

    repo.updateEndpoint(z230.id(), "10.1.0.230", 9230, "ONLINE");
    repo.updateEndpoint(z231.id(), "10.1.0.231", 9231, "OFFLINE");
    repo.updateEndpoint(z234.id(), "10.1.0.234", 9234, "PENDING");

    ZoneRegistry registry = new ZoneRegistry(repo);
    registry.refreshFromDatabase(1);

    assertThat(registry.getZoneEndpoint(1, 230)).isEqualTo(new EndpointTarget("10.1.0.230", 9230));
    assertThat(registry.getZoneEndpoint(1, 231)).isNull();
    assertThat(registry.getZoneEndpoint(1, 234)).isNull();
    assertThat(registry.getZoneEndpoint(1, 232)).isNull(); // unprovisioned zone

    // Transition 230 -> OFFLINE and verify refreshZoneEndpoint immediately stops routing to it
    repo.updateEndpoint(z230.id(), "10.1.0.230", 9230, "OFFLINE");
    assertThat(registry.refreshZoneEndpoint(1, 230)).isNull();

    // Transition 231 -> ONLINE with blank or wildcard 0.0.0.0 host -> still rejected
    repo.updateEndpoint(z231.id(), "   ", 9231, "ONLINE");
    assertThat(registry.refreshZoneEndpoint(1, 231)).isNull();
    repo.updateEndpoint(z231.id(), "0.0.0.0", 9231, "ONLINE");
    assertThat(registry.refreshZoneEndpoint(1, 231)).isNull();

    // Transition 231 -> ONLINE with valid host -> accepted
    repo.updateEndpoint(z231.id(), "10.1.0.231", 9231, "ONLINE");
    assertThat(registry.refreshZoneEndpoint(1, 231)).isEqualTo(new EndpointTarget("10.1.0.231", 9231));
  }
}

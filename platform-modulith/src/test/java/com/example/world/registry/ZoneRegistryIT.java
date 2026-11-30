package com.example.world.registry;

import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.protocol.EndpointTarget;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import com.example.support.PostgresTestSupport;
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
}

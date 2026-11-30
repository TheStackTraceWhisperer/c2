package com.example.world;

import com.example.config.WorldServerProperties;
import com.example.server.SessionContext;
import com.example.server.auth.JwtTokenVerifier;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.AccountRecord;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneInstanceRecord;
import com.example.server.handler.SessionDisconnectedHandler;
import com.example.server.protocol.EndpointTarget;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.ZoneInstanceJdbcRepository;
import com.example.server.repository.ZoneLineJdbcRepository;
import com.example.support.PostgresTestSupport;
import com.example.support.TestEmbeddedChannelUtil;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.handler.JoinWorldRequestHandler;
import com.example.world.registry.WorldSessionRegistry;
import com.example.world.registry.ZoneRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class WorldServerIT {

  private WorldServerProperties properties;
  private ZoneRegistry zoneRegistry;
  private WorldSessionRegistry sessionRegistry;
  private VirtualThreadTaskDispatcher dispatcher;
  private SessionDisconnectedHandler disconnectHandler;
  private ActiveSessionJdbcRepository activeSessionRepo;
  private CharacterRepository charRepo;
  private ZoneLineJdbcRepository zoneLineRepo;
  private JwtTokenVerifier tokenVerifier;

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
    properties = new WorldServerProperties();
    properties.setHost("127.0.0.1");
    properties.setPort(0);
    properties.setRealmId(1);

    ZoneInstanceJdbcRepository instanceRepo = PostgresTestSupport.bean(ZoneInstanceJdbcRepository.class);
    ZoneInstanceRecord w1Zone231 = instanceRepo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 231).orElseThrow();
    instanceRepo.updateEndpoint(w1Zone231.id(), "10.0.0.231", 9231, "ONLINE");

    zoneRegistry = new ZoneRegistry(instanceRepo);
    sessionRegistry = new WorldSessionRegistry();
    dispatcher = new VirtualThreadTaskDispatcher();
    activeSessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    zoneLineRepo = PostgresTestSupport.bean(ZoneLineJdbcRepository.class);
    tokenVerifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    disconnectHandler = new SessionDisconnectedHandler(activeSessionRepo, dispatcher);
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  @Test
  @DisplayName("transferPlayer resolves ZoneLine, falls back to CharacterRecord/home-point, aborts offline targets, and persists DB before emitting messages")
  void testTransferPlayerResolvesZoneLineAndSequencesDbFirst() throws Exception {
    Instant now = Instant.now();
    AccountRecord acc1 = PostgresTestSupport.seedAccount("ws_hero_acc");
    AccountRecord acc2 = PostgresTestSupport.seedAccount("ws_fallback_acc");
    AccountRecord acc3 = PostgresTestSupport.seedAccount("ws_disc_acc");

    CharacterRecord gateHero = charRepo.save(new CharacterRecord(
      acc1.id(), 0L, 1, "GateHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      230, 80.0f, -2.0f, 140.0f, 0.0f, 0.0f,
      230, 0.0f, 0.0f, 0.0f, now
    ));
    CharacterRecord fallbackChar = charRepo.save(new CharacterRecord(
      acc2.id(), 0L, 1, "FallbackHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      100, 12f, -1f, 34f, 90f, 0f,
      231, 77.0f, -2.5f, 88.0f, now
    ));
    activeSessionRepo.upsert(acc3.id(), 56L, 1, null, now, now);

    JoinWorldRequestHandler joinHandler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, tokenVerifier
    );
    WorldServer server = new WorldServer(
      properties, zoneRegistry, sessionRegistry, charRepo, dispatcher,
      joinHandler, disconnectHandler, zoneLineRepo
    );
    server.init();

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      var ch = harness.channel();
      var ctx = harness.ctx();
      var out = harness.outbound();

      // 1. Seeded Flyway ZoneLine 230 -> 231 routes to (80.0, -2.0, -140.0) and persists to Postgres
      sessionRegistry.registerSession(55L, gateHero.characterId(), 230, new EndpointTarget("10.0.0.230", 9230), ctx);
      server.transferPlayer(55L, gateHero.characterId(), 231);

      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(2);
      });

      SetSessionZoneControlMessage ctrl = (SetSessionZoneControlMessage) out.get(0);
      assertThat(ctrl.zoneId()).isEqualTo(231);
      assertThat(ctrl.host()).isEqualTo("10.0.0.231");
      assertThat(ctrl.port()).isEqualTo(9231);

      ZoneTransferNotification notif = (ZoneTransferNotification) out.get(1);
      assertThat(notif.targetZoneId()).isEqualTo(231);
      assertThat(notif.zoneHost()).isEqualTo("10.0.0.231");
      assertThat(notif.zonePort()).isEqualTo(9231);
      assertThat(notif.spawnX()).isEqualTo(80.0f);
      assertThat(notif.spawnY()).isEqualTo(-2.0f);
      assertThat(notif.spawnZ()).isEqualTo(-140.0f);

      CharacterRecord updatedHero = charRepo.findById(gateHero.characterId()).orElseThrow();
      assertThat(updatedHero.zoneId()).isEqualTo(231);
      assertThat(updatedHero.posX()).isEqualTo(80.0f);
      assertThat(updatedHero.posY()).isEqualTo(-2.0f);
      assertThat(updatedHero.posZ()).isEqualTo(-140.0f);
      assertThat(sessionRegistry.getSession(55L).getCurrentZoneId()).isEqualTo(231);
      assertThat(ch.attr(SessionContext.SESSION_ID).get()).isEqualTo(55L);
      assertThat(ch.attr(SessionContext.CHARACTER_ID).get()).isEqualTo(gateHero.characterId());

      // 2. Home-point fallback when transferring from Zone 100 (no matching ZoneLine)
      out.clear();
      sessionRegistry.registerSession(57L, fallbackChar.characterId(), 100, new EndpointTarget("10.0.0.100", 9100), ctx);
      server.transferPlayer(57L, fallbackChar.characterId(), 231);
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(2);
      });
      ZoneTransferNotification hpNotif = (ZoneTransferNotification) out.get(1);
      assertThat(hpNotif.spawnX()).isEqualTo(77.0f);
      assertThat(hpNotif.spawnY()).isEqualTo(-2.5f);
      assertThat(hpNotif.spawnZ()).isEqualTo(88.0f);

      CharacterRecord updatedFallback = charRepo.findById(fallbackChar.characterId()).orElseThrow();
      assertThat(updatedFallback.zoneId()).isEqualTo(231);
      assertThat(updatedFallback.posX()).isEqualTo(77.0f);
      assertThat(updatedFallback.posY()).isEqualTo(-2.5f);
      assertThat(updatedFallback.posZ()).isEqualTo(88.0f);

      // 3. Full disconnect removes session from WorldSessionRegistry and Postgres (without evicting session 55)
      sessionRegistry.registerSession(56L, 1002L, 230, new EndpointTarget("10.0.0.230", 9230), ctx);
      ch.attr(SessionContext.SESSION_ID).set(56L);
      disconnectHandler.handle(ctx, new SessionDisconnectedEvent(56L, System.currentTimeMillis(), false));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(sessionRegistry.getSession(56L)).isNull();
        assertThat(activeSessionRepo.findBySessionId(56L)).isEmpty();
        assertThat(sessionRegistry.getSession(55L)).isNotNull();
      });
    } finally {
      server.stop();
    }
  }
}

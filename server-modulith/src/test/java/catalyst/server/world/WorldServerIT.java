package catalyst.server.world;

import catalyst.server.config.WorldServerProperties;
import catalyst.server.core.SessionContext;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.data.zoneinstance.ZoneInstanceRecord;
import catalyst.server.entity.ZoneLineRecord;
import catalyst.server.handler.SessionDisconnectedHandler;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import catalyst.data.zoneinstance.ZoneInstanceJdbcRepository;
import catalyst.server.repository.ZoneLineJdbcRepository;
import catalyst.server.support.PostgresTestSupport;
import catalyst.server.support.TestEmbeddedChannelUtil;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.server.world.handler.JoinWorldRequestHandler;
import catalyst.server.world.registry.WorldSessionRegistry;
import catalyst.server.world.registry.ZoneRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class WorldServerIT {

  private WorldServerProperties properties;
  private ZoneInstanceJdbcRepository instanceRepo;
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

    instanceRepo = PostgresTestSupport.bean(ZoneInstanceJdbcRepository.class);
    ZoneInstanceRecord w1Zone230 = instanceRepo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 230).orElseThrow();
    instanceRepo.updateEndpoint(w1Zone230.id(), "10.0.0.230", 9230, "ONLINE");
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
  @DisplayName("V6 migration populates all authentic retail zone lines without Mog House or self-zone entries")
  void testV6RetailZoneLinesMigrationIntegrity() {
    List<ZoneLineRecord> allLines = new ArrayList<>();
    zoneLineRepo.findAll().forEach(allLines::add);

    assertThat(allLines.size()).isGreaterThan(700);
    assertThat(allLines).allSatisfy(line -> {
      assertThat(line.sourceZoneId()).isNotEqualTo(line.targetZoneId());
      assertThat(line.sourceZoneId()).isGreaterThan(0);
      assertThat(line.targetZoneId()).isGreaterThan(0);
      assertThat(line.name().toLowerCase()).doesNotContain("zmr");
      assertThat(line.name().toLowerCase()).doesNotContain("zms");
    });

    // Authentic retail S. San d'Oria (230) -> N. San d'Oria (231) gate must exist (replacing V1 synthetic placeholder)
    List<ZoneLineRecord> zone230Lines = zoneLineRepo.findBySourceZoneId(230);
    assertThat(zone230Lines).anySatisfy(line -> {
      assertThat(line.targetZoneId()).isEqualTo(231);
      assertThat(line.name()).contains("z6e4->z6f1");
      assertThat(line.destX()).isCloseTo(0.13f, within(0.5f));
      assertThat(line.destY()).isCloseTo(0.0f, within(0.5f));
      assertThat(line.destZ()).isCloseTo(-28.64f, within(0.5f));
    });
  }

  private void verifyV6ZoneTransfer(
      WorldServer server,
      TestEmbeddedChannelUtil.ChannelHarness harness,
      CharacterRecord gateHero,
      ZoneLineRecord expected230To231) {
    var out = harness.outbound();
    var ctx = harness.ctx();
    var ch = harness.channel();
    sessionRegistry.registerSession(55L, gateHero.characterId(), 230, new EndpointTarget("10.0.0.230", 9230), ctx);
    server.transferPlayer(55L, gateHero.characterId(), 231);

    await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
      harness.drain();
      assertThat(out).hasSize(1);
    });

    SetSessionZoneControlMessage ctrl = (SetSessionZoneControlMessage) out.get(0);
    assertThat(ctrl.sourceZoneId()).isEqualTo(230);
    assertThat(ctrl.zoneId()).isEqualTo(231);
    assertThat(ctrl.host()).isEqualTo("10.0.0.231");
    assertThat(ctrl.port()).isEqualTo(9231);
    assertThat(ctrl.destX()).isCloseTo(expected230To231.destX(), within(0.01f));
    assertThat(ctrl.destY()).isCloseTo(expected230To231.destY(), within(0.01f));
    assertThat(ctrl.destZ()).isCloseTo(expected230To231.destZ(), within(0.01f));
    assertThat(ctrl.destYaw()).isCloseTo(expected230To231.destYaw(), within(0.01f));
    assertThat(ctrl.notifyClient()).isTrue();

    CharacterRecord updatedHero = charRepo.findById(gateHero.characterId()).orElseThrow();
    assertThat(updatedHero.zoneId()).isEqualTo(231);
    assertThat(updatedHero.posX()).isCloseTo(expected230To231.destX(), within(0.01f));
    assertThat(updatedHero.posY()).isCloseTo(expected230To231.destY(), within(0.01f));
    assertThat(updatedHero.posZ()).isCloseTo(expected230To231.destZ(), within(0.01f));
    assertThat(sessionRegistry.getSession(55L).getCurrentZoneId()).isEqualTo(231);
    assertThat(ch.attr(SessionContext.SESSION_ID).get()).isEqualTo(55L);
    assertThat(ch.attr(SessionContext.CHARACTER_ID).get()).isEqualTo(gateHero.characterId());
  }

  private void verifyHomePointFallbackTransfer(
      WorldServer server,
      TestEmbeddedChannelUtil.ChannelHarness harness,
      CharacterRecord fallbackChar) {
    var out = harness.outbound();
    out.clear();
    sessionRegistry.registerSession(57L, fallbackChar.characterId(), 102, new EndpointTarget("10.0.0.102", 9102), harness.ctx());
    server.transferPlayer(57L, fallbackChar.characterId(), 231);
    await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
      harness.drain();
      assertThat(out).hasSize(1);
    });
    SetSessionZoneControlMessage hpCtrl = (SetSessionZoneControlMessage) out.get(0);
    assertThat(hpCtrl.destX()).isEqualTo(77.0f);
    assertThat(hpCtrl.destY()).isEqualTo(-2.5f);
    assertThat(hpCtrl.destZ()).isEqualTo(88.0f);

    CharacterRecord updatedFallback = charRepo.findById(fallbackChar.characterId()).orElseThrow();
    assertThat(updatedFallback.zoneId()).isEqualTo(231);
    assertThat(updatedFallback.posX()).isEqualTo(77.0f);
    assertThat(updatedFallback.posY()).isEqualTo(-2.5f);
    assertThat(updatedFallback.posZ()).isEqualTo(88.0f);
  }

  @Test
  @DisplayName("transferPlayer resolves authentic V6 ZoneLine, falls back to home-point, persists DB before emitting enriched SetSessionZoneControlMessage, and handles disconnects")
  void testTransferPlayerResolvesV6ZoneLineAndSequencesDbFirst() throws Exception {
    Instant now = Instant.now();
    AccountRecord acc1 = PostgresTestSupport.seedAccount("ws_hero_acc");
    AccountRecord acc2 = PostgresTestSupport.seedAccount("ws_fallback_acc");
    AccountRecord acc3 = PostgresTestSupport.seedAccount("ws_disc_acc");

    CharacterRecord gateHero = charRepo.save(new CharacterRecord(
      acc1.id(), 0L, 1, "GateHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      230, 0.0f, -2.0f, 52.0f, 0.0f, 0.0f,
      230, 0.0f, 0.0f, 0.0f, now
    ));
    CharacterRecord fallbackChar = charRepo.save(new CharacterRecord(
      acc2.id(), 0L, 1, "FallbackHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      102, 12f, -1f, 34f, 90f, 0f,
      231, 77.0f, -2.5f, 88.0f, now
    ));
    activeSessionRepo.upsert(acc3.id(), 56L, 1, null, now, now);

    ZoneLineRecord expected230To231 = zoneLineRepo.findBySourceZoneId(230).stream()
      .filter(l -> l.targetZoneId() == 231)
      .findFirst()
      .orElseThrow();

    JoinWorldRequestHandler joinHandler = new JoinWorldRequestHandler(
      charRepo, zoneRegistry, sessionRegistry, dispatcher, properties, tokenVerifier
    );
    WorldServer server = new WorldServer(
      properties, zoneRegistry, sessionRegistry, charRepo, dispatcher,
      joinHandler, disconnectHandler, zoneLineRepo
    );
    server.init();

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      verifyV6ZoneTransfer(server, harness, gateHero, expected230To231);
      verifyHomePointFallbackTransfer(server, harness, fallbackChar);

      sessionRegistry.registerSession(56L, 1002L, 230, new EndpointTarget("10.0.0.230", 9230), harness.ctx());
      harness.channel().attr(SessionContext.SESSION_ID).set(56L);
      disconnectHandler.handle(harness.ctx(), new SessionDisconnectedEvent(56L, System.currentTimeMillis(), false));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        assertThat(sessionRegistry.getSession(56L)).isNull();
        assertThat(activeSessionRepo.findBySessionId(56L)).isEmpty();
        assertThat(sessionRegistry.getSession(55L)).isNotNull();
      });
    } finally {
      server.stop();
    }
  }

  @Test
  @DisplayName("Unavailable target zone rejects WorldWarpRequest and ZoneTransferRequest without touching Postgres or WorldSessionRegistry")
  void testUnavailableZoneRejectsWithoutMutatingDbOrSession() throws Exception {
    Instant now = Instant.now();
    AccountRecord acc = PostgresTestSupport.seedAccount("ws_offline_acc");
    CharacterRecord hero = charRepo.save(new CharacterRecord(
      acc.id(), 0L, 1, "OfflineTester", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      230, 12.5f, -2.0f, 34.5f, 45.0f, 0.0f,
      230, 12.5f, -2.0f, 34.5f, now
    ));

    // Mark Zone 234 OFFLINE in DB; Zone 232 has no row in infra.zone_instances at all
    ZoneInstanceRecord z234 = instanceRepo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 234).orElseThrow();
    instanceRepo.updateEndpoint(z234.id(), "10.0.0.234", 9234, "OFFLINE");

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
      ch.attr(SessionContext.SESSION_ID).set(70L);
      ch.attr(SessionContext.CHARACTER_ID).set(hero.characterId());
      sessionRegistry.registerSession(70L, hero.characterId(), 230, new EndpointTarget("10.0.0.230", 9230), ctx);

      // 1. WorldWarpRequest to unprovisioned Zone 232 -> rejected with ZONE_UNAVAILABLE (no abort needed since not from zoneline)
      server.handleWorldWarpRequest(ctx, new WorldWarpRequest(232));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(1);
      });
      ZoneTransferRejectedNotification warpRej = (ZoneTransferRejectedNotification) out.get(0);
      assertThat(warpRej.targetZoneId()).isEqualTo(232);
      assertThat(warpRej.reasonCode()).isEqualTo(ZoneTransferRejectedNotification.ZONE_UNAVAILABLE);

      // DB and WorldSessionRegistry MUST be completely untouched
      CharacterRecord afterWarp = charRepo.findById(hero.characterId()).orElseThrow();
      assertThat(afterWarp.zoneId()).isEqualTo(230);
      assertThat(afterWarp.posX()).isEqualTo(12.5f);
      assertThat(sessionRegistry.getSession(70L).getCurrentZoneId()).isEqualTo(230);

      // 2. ZoneTransferRequestControlMessage to OFFLINE Zone 234 -> emits BOTH RejectedNotification AND AbortedControlMessage
      out.clear();
      server.handleZoneTransferRequest(ctx, new ZoneTransferRequestControlMessage(
        230, 234, -10f, 0f, -20f, 90f, 0f, 1000
      ));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(2);
      });
      assertThat(out.get(0)).isInstanceOf(ZoneTransferRejectedNotification.class);
      assertThat(((ZoneTransferRejectedNotification) out.get(0)).targetZoneId()).isEqualTo(234);
      assertThat(out.get(1)).isInstanceOf(ZoneTransferAbortedControlMessage.class);
      ZoneTransferAbortedControlMessage abort = (ZoneTransferAbortedControlMessage) out.get(1);
      assertThat(abort.sourceZoneId()).isEqualTo(230);
      assertThat(abort.targetZoneId()).isEqualTo(234);

      // DB and WorldSessionRegistry still untouched
      assertThat(charRepo.findById(hero.characterId()).orElseThrow().zoneId()).isEqualTo(230);
      assertThat(sessionRegistry.getSession(70L).getCurrentZoneId()).isEqualTo(230);
    } finally {
      server.stop();
    }
  }

  @Test
  @DisplayName("ZoneTransferFailedControlMessage rolls back DB position/zone, restores WorldSessionRegistry, and evicts target zone cache")
  void testZoneTransferFailedRollsBackDbAndSessionRegistry() throws Exception {
    Instant now = Instant.now();
    AccountRecord acc = PostgresTestSupport.seedAccount("ws_rollback_acc");
    CharacterRecord hero = charRepo.save(new CharacterRecord(
      acc.id(), 0L, 1, "RollbackHero", (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      230, 15.0f, -2.0f, 40.0f, 123.0f, 0.0f,
      230, 15.0f, -2.0f, 40.0f, now
    ));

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
      ch.attr(SessionContext.SESSION_ID).set(88L);
      ch.attr(SessionContext.CHARACTER_ID).set(hero.characterId());
      EndpointTarget ep230 = new EndpointTarget("10.0.0.230", 9230);
      sessionRegistry.registerSession(88L, hero.characterId(), 230, ep230, ctx);

      // 1. Initiate transfer 230 -> 231 (persists 231 and emits SetSessionZoneControlMessage)
      server.handleWorldWarpRequest(ctx, new WorldWarpRequest(231));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(out).hasSize(1);
      });
      assertThat(charRepo.findById(hero.characterId()).orElseThrow().zoneId()).isEqualTo(231);
      assertThat(sessionRegistry.getSession(88L).getCurrentZoneId()).isEqualTo(231);

      // 2. Gateway reports pre-connect failure -> World rolls back DB + WorldSessionRegistry and evicts cache
      ZoneInstanceRecord z231 = instanceRepo.findByWorldIdAndZoneIdAndIsStaticTrue(1, 231).orElseThrow();
      instanceRepo.updateEndpoint(z231.id(), "", 9231, "OFFLINE");

      server.handleZoneTransferFailed(ctx, new ZoneTransferFailedControlMessage(230, 231, "connect timeout"));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        CharacterRecord rolledBack = charRepo.findById(hero.characterId()).orElseThrow();
        assertThat(rolledBack.zoneId()).isEqualTo(230);
        assertThat(rolledBack.posX()).isEqualTo(15.0f);
        assertThat(rolledBack.posY()).isEqualTo(-2.0f);
        assertThat(rolledBack.posZ()).isEqualTo(40.0f);
        assertThat(rolledBack.rotYaw()).isEqualTo(123.0f);
        assertThat(sessionRegistry.getSession(88L).getCurrentZoneId()).isEqualTo(230);
        assertThat(sessionRegistry.getSession(88L).getCurrentZoneEndpoint()).isEqualTo(ep230);
        assertThat(zoneRegistry.getZoneEndpoint(1, 231)).isNull();
      });
    } finally {
      server.stop();
    }
  }
}

package com.example.zone.engine;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.protocol.MovementFlags;
import com.example.common.protocol.ProtocolConstants;
import com.example.config.ZoneServerProperties;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.AccountRecord;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.NpcRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.protocol.ZoneTransferRequestControlMessage;
import com.example.server.repository.CharacterJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.NpcJdbcRepository;
import com.example.server.repository.ZoneLineJdbcRepository;
import com.example.support.PostgresTestSupport;
import com.example.support.SyntheticCollisionFixtures;
import com.example.support.TestEmbeddedChannelUtil;
import com.example.zone.collision.ZoneCollisionService;
import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.example.zone.dto.EntityMovementUpdate;
import com.example.zone.dto.EntitySpawnRecord;
import com.example.zone.dto.PlayerMovementRequest;
import com.example.zone.dto.PlayerMovementResponse;
import com.example.zone.dto.ZoneStateDeltaMessage;
import com.example.zone.patrol.NpcPatrolSimulation;
import com.example.zone.spatial.SpatialGrid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class ZoneSimulationEngineIT {

  private static final int TEST_ZONE_ID = 901;

  private ZoneServerProperties props;
  private SpatialGrid spatialGrid;
  private CharacterJdbcRepository charJdbcRepo;
  private CharacterRepository charRepo;
  private NpcJdbcRepository npcRepo;
  private ZoneLineJdbcRepository zoneLineRepo;
  private VirtualThreadTaskDispatcher dispatcher;
  private ZoneCollisionService collisionService;
  private ZoneSimulationEngine engine;
  private AccountRecord defaultAccount;

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
    PostgresTestSupport.ensureTestZone(TEST_ZONE_ID);

    props = new ZoneServerProperties();
    props.setHost("127.0.0.1");
    props.setPort(9000);
    props.setZoneId(TEST_ZONE_ID);
    props.setCollisionEnabled(false);

    spatialGrid = new SpatialGrid();
    charJdbcRepo = PostgresTestSupport.bean(CharacterJdbcRepository.class);
    charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    npcRepo = PostgresTestSupport.bean(NpcJdbcRepository.class);
    zoneLineRepo = PostgresTestSupport.bean(ZoneLineJdbcRepository.class);
    dispatcher = new VirtualThreadTaskDispatcher();
    collisionService = new ZoneCollisionService(props);
    defaultAccount = PostgresTestSupport.seedAccount("zone_sim_owner");
    engine = createEngine(props, spatialGrid, charRepo, collisionService, new NpcPatrolSimulation());
  }

  @AfterEach
  void tearDown() {
    if (engine != null) {
      engine.stop();
    }
    if (dispatcher != null) {
      dispatcher.shutdown();
    }
  }

  @Test
  @DisplayName("Town NPCs (including patrolling NPCs) are spawned and excluded from database persistence, and disappear NPCs are skipped")
  void testNpcExcludedFromPersistence() {
    ZoneServerProperties retailProps = new ZoneServerProperties();
    retailProps.setHost("127.0.0.1");
    retailProps.setPort(9000);
    retailProps.setZoneId(230); // Real Flyway-seeded Southern San d'Oria (Ceraule 17719297, Glenne 17719328, Claidie 17719370 disappear)
    retailProps.setCollisionEnabled(false);

    CharacterRecord observerRec = seedCharacter(defaultAccount.id(), 1, "Zone230Observer", 230, -90.0f, 0.0f, -20.0f);

    ZoneSimulationEngine engineWithNpcs = createEngine(
      retailProps, new SpatialGrid(), charRepo, new ZoneCollisionService(retailProps), new NpcPatrolSimulation()
    );

    try (var observer = TestEmbeddedChannelUtil.createHarness()) {
      engineWithNpcs.start();
      engineWithNpcs.enqueueMovement(
        observer.ctx(), 101L, observerRec.characterId(),
        new PlayerMovementRequest(-90.5f, 0.0f, -20.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 1L)
      );

      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        observer.drain();
        Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
        assertThat(spawns).containsKeys(17719297L, 17719328L);
        assertThat(spawns).doesNotContainKey(17719370L);

        List<EntityMovementUpdate> glenneUpdates = collectUpdatesFor(observer, 17719328L);
        assertThat(glenneUpdates).isNotEmpty();
      });
    } finally {
      engineWithNpcs.stop();
    }

    // Real Postgres persistence: observer coordinates flushed, NPCs never inserted into player.characters
    CharacterRecord persistedObserver = charRepo.findById(observerRec.characterId()).orElseThrow();
    assertThat(persistedObserver.posX()).isEqualTo(-90.5f);
    assertThat(charRepo.findById(17719297L)).isEmpty();
    assertThat(charRepo.findById(17719328L)).isEmpty();
    assertThat(charRepo.findById(17719370L)).isEmpty();
  }

  @Test
  @DisplayName("LSB Spawn Filter: authentic NPC loading broadcasts valid actors via AoI and skips doors, ships, status_4, blanks, zero-model standard, and cutscene_only")
  void testLoadAuthenticNpcsAppliesNpcSpawnFilter() {
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010001L, "Ceraule", -86.077f, 1.999f, -34.793f, (short) 115,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 14,
      "equipped", (short) 3, (short) 2, 4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010002L, "Well", -25.189f, -2.000f, 39.299f, (short) 64,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 996, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010003L, "Chocobo", 9.956f, -3.000f, -110.892f, (short) 0,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1,
      "chocobo", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010004L, "_6r0", 12.0f, 0.0f, 15.0f, (short) 0,
      TEST_ZONE_ID, "normal", 4099, (short) 0, (short) 0, 0,
      "door", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010005L, "Ship_Trigger", 0.0f, 0.0f, 0.0f, (short) 0,
      TEST_ZONE_ID, "normal", 0, (short) 0, (short) 0, 0,
      "ship", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010006L, "HiddenEventNpc", 5.0f, 0.0f, 5.0f, (short) 0,
      TEST_ZONE_ID, "status_4", 27, (short) 0, (short) 32, 0,
      "equipped", (short) 1, (short) 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010007L, "blank", 0.0f, 0.0f, 0.0f, (short) 0,
      TEST_ZONE_ID, "normal", 2327, (short) 0, (short) 32, 0,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 963, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010008L, "CutsceneActor", 1.0f, 0.0f, 1.0f, (short) 0,
      TEST_ZONE_ID, "cutscene_only", 27, (short) 0, (short) 32, 0,
      "equipped", (short) 1, (short) 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9010009L, "UnmodeledTrigger", 2.0f, 0.0f, 2.0f, (short) 0,
      TEST_ZONE_ID, "normal", 27, (short) 0, (short) 32, 0,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false
    ));

    CharacterRecord northRec = seedCharacter(defaultAccount.id(), 1, "ObsNorth", TEST_ZONE_ID, -25.0f, 0.0f, 0.0f);
    CharacterRecord southRec = seedCharacter(defaultAccount.id(), 1, "ObsSouth", TEST_ZONE_ID, 0.0f, 0.0f, -100.0f);

    ZoneSimulationEngine filteredEngine = createEngine(
      props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation()
    );

    try (var obsNorth = TestEmbeddedChannelUtil.createHarness();
         var obsSouth = TestEmbeddedChannelUtil.createHarness()) {
      filteredEngine.start();
      filteredEngine.enqueueMovement(
        obsNorth.ctx(), 201L, northRec.characterId(),
        new PlayerMovementRequest(-25.0f, 0.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
      );
      filteredEngine.enqueueMovement(
        obsSouth.ctx(), 202L, southRec.characterId(),
        new PlayerMovementRequest(0.0f, 0.0f, -100.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
      );

      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        obsNorth.drain();
        obsSouth.drain();
        Map<Long, EntitySpawnRecord> northSpawns = collectSpawns(obsNorth);
        Map<Long, EntitySpawnRecord> southSpawns = collectSpawns(obsSouth);

        assertThat(northSpawns).containsKeys(9010001L, 9010002L);
        assertThat(northSpawns).doesNotContainKeys(
          9010004L, 9010005L, 9010006L, 9010007L, 9010008L, 9010009L
        );
        assertThat(southSpawns).containsKey(9010003L);
      });
    } finally {
      filteredEngine.stop();
    }
  }

  @Test
  @DisplayName("Non-blocking first-movement registration: deduplicates async DB loads via commandQueue without stalling tick")
  void testNonBlockingFirstMovementRegistration() throws Exception {
    CharacterRecord walkerRecord = seedCharacter(defaultAccount.id(), 1, "AsyncWalker", TEST_ZONE_ID, 10.0f, 0.0f, 10.0f);
    CharacterRecord loadedRecord = seedCharacter(defaultAccount.id(), 1, "AlreadyLoaded", TEST_ZONE_ID, 20.0f, 0.0f, 20.0f);
    long walkerId = walkerRecord.characterId();

    CountDownLatch dbStarted = new CountDownLatch(1);
    CountDownLatch dbRelease = new CountDownLatch(1);
    AtomicInteger findByIdCalls = new AtomicInteger(0);

    CharacterRepository slowPgRepo = new CharacterRepository(charJdbcRepo) {
      @Override
      public Optional<CharacterRecord> findById(long id) {
        if (id == walkerId) {
          findByIdCalls.incrementAndGet();
          dbStarted.countDown();
          try {
            dbRelease.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        }
        return super.findById(id);
      }
    };

    VirtualThreadTaskDispatcher asyncDispatcher = new VirtualThreadTaskDispatcher();
    ZoneSimulationEngine asyncEngine = new ZoneSimulationEngine(
      props, spatialGrid, slowPgRepo, zoneLineRepo, asyncDispatcher, collisionService, new NpcPatrolSimulation(), npcRepo, null
    );

    try (var h1 = TestEmbeddedChannelUtil.createHarness();
         var h2 = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(asyncEngine, h2, 2002L, loadedRecord);
      h2.outbound().clear();

      // Send two rapid movements for unregistered walkerId AND one for registered loadedRecord
      asyncEngine.enqueueMovement(h1.ctx(), 2001L, walkerId, new PlayerMovementRequest(10.5f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 1L));
      asyncEngine.enqueueMovement(h1.ctx(), 2001L, walkerId, new PlayerMovementRequest(11.0f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
      asyncEngine.enqueueMovement(h2.ctx(), 2002L, loadedRecord.characterId(), new PlayerMovementRequest(20.5f, 0f, 20f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));

      long startNs = System.nanoTime();
      asyncEngine.tick();
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
      assertThat(elapsedMs).isLessThan(2000L);
      assertThat(dbRelease.getCount()).isEqualTo(1L);

      assertThat(h2.outbound()).anySatisfy(p -> {
        assertThat(p).isInstanceOf(PlayerMovementResponse.class);
        assertThat(((PlayerMovementResponse) p).x()).isEqualTo(20.5f);
      });

      assertThat(dbStarted.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(findByIdCalls.get()).isEqualTo(1);
      assertThat(h1.outbound()).isEmpty();

      dbRelease.countDown();
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        asyncEngine.tick();
        List<PlayerMovementResponse> responses = collectMovementResponses(h1);
        assertThat(responses).hasSize(2);
        assertThat(responses.get(1).x()).isEqualTo(11.0f);
      });

      assertThat(findByIdCalls.get()).isEqualTo(1);
    } finally {
      asyncEngine.stop();
      asyncDispatcher.shutdown();
    }
  }

  @Test
  @DisplayName("Stationary quietude: AoI delta broadcasts cease when idle while persistence writes still flush dirty state to Postgres on stop")
  void testStationaryQuietudeClearsNetworkDirty() {
    CharacterRecord observerRec = seedCharacter(defaultAccount.id(), 1, "Observer", TEST_ZONE_ID, 0f, 0f, 0f);
    CharacterRecord neighborRec = seedCharacter(defaultAccount.id(), 1, "Neighbor", TEST_ZONE_ID, 5f, 0f, 0f);

    try (var h1 = TestEmbeddedChannelUtil.createHarness();
         var h2 = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(engine, h1, 501L, observerRec);
      registerPlayerViaMovement(engine, h2, 502L, neighborRec);

      List<ZoneStateDeltaMessage> initialDeltas = h1.outbound().stream()
        .filter(ZoneStateDeltaMessage.class::isInstance)
        .map(ZoneStateDeltaMessage.class::cast)
        .toList();
      assertThat(initialDeltas).hasSize(1);
      assertThat(initialDeltas.get(0).spawns()).extracting(EntitySpawnRecord::characterId).containsExactly(neighborRec.characterId());

      h1.outbound().clear();
      for (int i = 0; i < 20; i++) {
        engine.tick();
      }
      assertThat(h1.outbound().stream().filter(ZoneStateDeltaMessage.class::isInstance)).isEmpty();

      engine.enqueueMovement(h2.ctx(), 502L, neighborRec.characterId(), new PlayerMovementRequest(5.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
      engine.tick();

      List<ZoneStateDeltaMessage> moveDeltas = h1.outbound().stream()
        .filter(ZoneStateDeltaMessage.class::isInstance)
        .map(ZoneStateDeltaMessage.class::cast)
        .toList();
      assertThat(moveDeltas).hasSize(1);
      assertThat(moveDeltas.get(0).updates()).hasSize(1);
      assertThat(moveDeltas.get(0).updates().get(0).characterId()).isEqualTo(neighborRec.characterId());
      assertThat(moveDeltas.get(0).updates().get(0).x()).isEqualTo(5.5f);

      h1.outbound().clear();
      for (int i = 0; i < 10; i++) {
        engine.tick();
      }
      assertThat(h1.outbound().stream().filter(ZoneStateDeltaMessage.class::isInstance)).isEmpty();
    }

    engine.stop();
    CharacterRecord persistedNeighbor = charRepo.findById(neighborRec.characterId()).orElseThrow();
    assertThat(persistedNeighbor.posX()).isEqualTo(5.5f);
  }

  @Test
  @DisplayName("AoI chunking: 260 nearby entities chunked under MAX_PAYLOAD_SIZE (16 KB) for both spawns and updates")
  void testAoIChunkingOver250EntitiesUnderMaxPayload() {
    CharacterRecord observerRec = seedCharacter(defaultAccount.id(), 1, "CrowdObserver", TEST_ZONE_ID, 0f, 0f, 0f);

    List<CharacterRecord> peerRecords = new ArrayList<>(260);
    List<TestEmbeddedChannelUtil.ChannelHarness> peerHarnesses = new ArrayList<>(260);
    try (var observerHarness = TestEmbeddedChannelUtil.createHarness()) {
      for (int i = 1; i <= 260; i++) {
        float px = (i % 20) * 0.5f;
        float pz = (i / 20) * 0.5f;
        CharacterRecord peer = seedCharacter(defaultAccount.id(), 1, "Citizen_" + i + "_WithLongName", TEST_ZONE_ID, px, 0f, pz);
        peerRecords.add(peer);
        TestEmbeddedChannelUtil.ChannelHarness peerHarness = TestEmbeddedChannelUtil.createHarness();
        peerHarnesses.add(peerHarness);
        engine.enqueueMovement(
          peerHarness.ctx(), 6000L + i, peer.characterId(),
          new PlayerMovementRequest(px, 0f, pz, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
        );
      }

      await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
        engine.tick();
        for (TestEmbeddedChannelUtil.ChannelHarness peerHarness : peerHarnesses) {
          assertThat(collectMovementResponses(peerHarness)).isNotEmpty();
        }
      });

      registerPlayerViaMovement(engine, observerHarness, 600L, observerRec);

      List<ZoneStateDeltaMessage> spawnDeltas = observerHarness.outbound().stream()
        .filter(ZoneStateDeltaMessage.class::isInstance)
        .map(ZoneStateDeltaMessage.class::cast)
        .toList();

      assertThat(spawnDeltas.size()).isGreaterThanOrEqualTo(9);
      Set<Long> spawnedIds = new HashSet<>();
      for (ZoneStateDeltaMessage delta : spawnDeltas) {
        assertThat(delta.spawns().size()).isLessThanOrEqualTo(ZoneSimulationEngine.MAX_SPAWNS_PER_DELTA);
        byte[] serialized = ForySerializationProvider.get().serialize(delta);
        assertThat(serialized.length).isLessThan(ProtocolConstants.MAX_PAYLOAD_SIZE);
        delta.spawns().forEach(s -> spawnedIds.add(s.characterId()));
      }
      assertThat(spawnedIds).hasSize(260);

      observerHarness.outbound().clear();
      for (int i = 0; i < 260; i++) {
        CharacterRecord peer = peerRecords.get(i);
        float px = ((i + 1) % 20) * 0.5f + 0.5f;
        float pz = ((i + 1) / 20) * 0.5f;
        engine.enqueueMovement(
          peerHarnesses.get(i).ctx(), 6001L + i, peer.characterId(),
          new PlayerMovementRequest(px, 0f, pz, 1.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 2L)
        );
      }
      engine.tick();

      List<ZoneStateDeltaMessage> updateDeltas = observerHarness.outbound().stream()
        .filter(ZoneStateDeltaMessage.class::isInstance)
        .map(ZoneStateDeltaMessage.class::cast)
        .toList();
      assertThat(updateDeltas.size()).isGreaterThanOrEqualTo(5);
      int totalUpdates = 0;
      for (ZoneStateDeltaMessage delta : updateDeltas) {
        assertThat(delta.updates().size()).isLessThanOrEqualTo(ZoneSimulationEngine.MAX_UPDATES_PER_DELTA);
        byte[] serialized = ForySerializationProvider.get().serialize(delta);
        assertThat(serialized.length).isLessThan(ProtocolConstants.MAX_PAYLOAD_SIZE);
        totalUpdates += delta.updates().size();
      }
      assertThat(totalUpdates).isEqualTo(260);
    } finally {
      for (TestEmbeddedChannelUtil.ChannelHarness peerHarness : peerHarnesses) {
        peerHarness.close();
      }
    }
  }

  @Test
  @DisplayName("Anti-cheat: rejects NaN/Inf inputs, clamps velocity magnitude, enforces per-tick displacement budget, and preserves velocity when reconciled")
  void testNanAndSameTickSpeedHackRejection() {
    CharacterRecord targetRec = seedCharacter(defaultAccount.id(), 1, "AntiCheatTarget", TEST_ZONE_ID, 10.0f, 0.0f, 10.0f);

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(engine, harness, 701L, targetRec);
      harness.outbound().clear();

      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        10.5f, 0f, 10f, 2.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 2L));
      engine.tick();

      PlayerMovementResponse baselineResp = collectMovementResponses(harness).get(0);
      float authX = baselineResp.x();
      float authVx = baselineResp.vx();
      assertThat(authX).isCloseTo(10.6f, within(0.01f));
      assertThat(authVx).isEqualTo(2.0f);

      harness.outbound().clear();
      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        Float.NaN, 0f, 10f, 5f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 3L));
      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        11f, Float.POSITIVE_INFINITY, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 4L));
      engine.tick();

      List<PlayerMovementResponse> nanResponses = collectMovementResponses(harness);
      assertThat(nanResponses).hasSize(2);
      assertThat(nanResponses).allSatisfy(r -> {
        assertThat(r.reconciled()).isTrue();
        assertThat(r.x()).isEqualTo(authX);
        assertThat(r.vx()).isEqualTo(authVx);
      });

      harness.outbound().clear();
      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        authX, 0f, 10f, 5000.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 5L));
      engine.tick();

      PlayerMovementResponse clampedResp = collectMovementResponses(harness).get(0);
      assertThat(clampedResp.reconciled()).isFalse();
      assertThat(clampedResp.vx()).isEqualTo(ZoneSimulationEngine.MAX_SPEED_UNITS_PER_SEC);
      assertThat(clampedResp.x()).isCloseTo(authX + ZoneSimulationEngine.MAX_SPEED_UNITS_PER_SEC * 0.05f,
        within(0.01f));

      harness.outbound().clear();
      float beforeBurstX = clampedResp.x();
      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        beforeBurstX + 1.8f, 0f, 10f, 1.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 6L));
      engine.enqueueMovement(harness.ctx(), 701L, targetRec.characterId(), new PlayerMovementRequest(
        beforeBurstX + 3.6f, 0f, 10f, 99.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 7L));
      engine.tick();

      List<PlayerMovementResponse> burstResponses = collectMovementResponses(harness);
      assertThat(burstResponses).hasSize(2);
      assertThat(burstResponses.get(0).reconciled()).isFalse();
      assertThat(burstResponses.get(1).reconciled()).isTrue();
      assertThat(burstResponses.get(1).x()).isEqualTo(burstResponses.get(0).x());
      assertThat(burstResponses.get(0).vx()).isEqualTo(1.0f);
      assertThat(burstResponses.get(1).vx()).isEqualTo(1.0f);
    }
  }

  @Test
  @DisplayName("Multi-tick airborne ascent clamps at ZoneCollisionService maxJumpHeight above ground floor")
  void testMultiTickJumpHeightClampingEnforcesMaxJumpHeight() {
    ZoneServerProperties collisionProps = new ZoneServerProperties();
    collisionProps.setHost("127.0.0.1");
    collisionProps.setPort(9000);
    collisionProps.setZoneId(TEST_ZONE_ID);
    collisionProps.setCollisionEnabled(true);

    ZoneCollisionService svc = new ZoneCollisionService(
      collisionProps,
      zoneId -> zoneId == TEST_ZONE_ID ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
    );
    svc.init();

    CharacterRecord jumperRec = seedCharacter(defaultAccount.id(), 1, "Jumper", TEST_ZONE_ID, 10.0f, 2.0f, 10.0f);

    ZoneSimulationEngine colEngine = createEngine(
      collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation()
    );
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(colEngine, harness, 711L, jumperRec);

      colEngine.enqueueMovement(harness.ctx(), 711L, jumperRec.characterId(), new PlayerMovementRequest(
        10.0f, 0.0f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 2L));
      colEngine.tick();

      harness.outbound().clear();
      colEngine.enqueueMovement(harness.ctx(), 711L, jumperRec.characterId(), new PlayerMovementRequest(
        10.0f, -2.2f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 3L));
      colEngine.tick();

      PlayerMovementResponse clamped = collectMovementResponses(harness).get(0);
      float expectedClampedY = 2.0f - collisionProps.getMaxJumpHeight();
      assertThat(clamped.reconciled()).isTrue();
      assertThat(clamped.y()).isCloseTo(expectedClampedY, within(0.001f));
    } finally {
      colEngine.stop();
    }

    CharacterRecord persisted = charRepo.findById(jumperRec.characterId()).orElseThrow();
    assertThat(persisted.posY()).isCloseTo(2.0f - collisionProps.getMaxJumpHeight(), within(0.001f));
  }

  @Test
  @DisplayName("Single-tick vertical teleport exceeding MAX_DISTANCE_PER_TICK reconciles back to authoritative ground height")
  void testSingleTickVerticalTeleportReconcilesToGround() {
    ZoneServerProperties collisionProps = new ZoneServerProperties();
    collisionProps.setHost("127.0.0.1");
    collisionProps.setPort(9000);
    collisionProps.setZoneId(TEST_ZONE_ID);
    collisionProps.setCollisionEnabled(true);

    ZoneCollisionService svc = new ZoneCollisionService(
      collisionProps,
      zoneId -> zoneId == TEST_ZONE_ID ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
    );
    svc.init();

    CharacterRecord teleporterRec = seedCharacter(defaultAccount.id(), 1, "Teleporter", TEST_ZONE_ID, 10.0f, 2.0f, 10.0f);

    ZoneSimulationEngine colEngine = createEngine(
      collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation()
    );
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(colEngine, harness, 712L, teleporterRec);

      harness.outbound().clear();
      colEngine.enqueueMovement(harness.ctx(), 712L, teleporterRec.characterId(), new PlayerMovementRequest(
        10.0f, -40.0f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 2L));
      colEngine.tick();

      PlayerMovementResponse rejected = collectMovementResponses(harness).get(0);
      assertThat(rejected.reconciled()).isTrue();
      assertThat(rejected.y()).isEqualTo(2.0f);
    } finally {
      colEngine.stop();
    }

    CharacterRecord persisted = charRepo.findById(teleporterRec.characterId()).orElseThrow();
    assertThat(persisted.posY()).isEqualTo(2.0f);
  }

  @Test
  @DisplayName("Actor model safety: removeEntityBySession routes via commandQueue (despawning & flushing to Postgres on tick) and movementQueue enforces 4096 cap")
  void testCommandQueueDisconnectAndMovementQueueCap() {
    CharacterRecord disconnectRec = seedCharacter(defaultAccount.id(), 1, "DisconnectHero", TEST_ZONE_ID, 1.0f, 0f, 1.0f);
    CharacterRecord observerRec = seedCharacter(defaultAccount.id(), 1, "WatcherHero", TEST_ZONE_ID, 2.0f, 0f, 1.0f);
    CharacterRecord floodRec = seedCharacter(defaultAccount.id(), 1, "FloodHero", TEST_ZONE_ID, 0f, 0f, 0f);

    try (var harness = TestEmbeddedChannelUtil.createHarness();
         var watcher = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(engine, harness, 911L, disconnectRec);
      registerPlayerViaMovement(engine, watcher, 913L, observerRec);
      watcher.outbound().clear();

      engine.enqueueMovement(harness.ctx(), 911L, disconnectRec.characterId(),
        new PlayerMovementRequest(2.0f, 0f, 1.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
      engine.tick();
      watcher.outbound().clear();

      // removeEntityBySession must NOT despawn or flush until next tick() drains commandQueue
      engine.removeEntityBySession(911L);
      assertThat(charRepo.findById(disconnectRec.characterId()).orElseThrow().posX()).isEqualTo(1.0f);
      assertThat(watcher.outbound()).isEmpty();

      engine.tick();
      List<ZoneStateDeltaMessage> despawnDeltas = watcher.outbound().stream()
        .filter(ZoneStateDeltaMessage.class::isInstance)
        .map(ZoneStateDeltaMessage.class::cast)
        .toList();
      assertThat(despawnDeltas).hasSize(1);
      assertThat(despawnDeltas.get(0).despawns()).containsExactly(disconnectRec.characterId());

      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() ->
        assertThat(charRepo.findById(disconnectRec.characterId()).orElseThrow().posX()).isEqualTo(2.0f)
      );

      // Movement queue cap: enqueue 4200 movements and verify excess is dropped cleanly
      try (var floodHarness = TestEmbeddedChannelUtil.createHarness()) {
        registerPlayerViaMovement(engine, floodHarness, 912L, floodRec);

        PlayerMovementRequest req = new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 2L);
        for (int i = 0; i < ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE + 100; i++) {
          engine.enqueueMovement(floodHarness.ctx(), 912L, floodRec.characterId(), req);
        }
        floodHarness.outbound().clear();
        engine.tick();
        long responseCount = collectMovementResponses(floodHarness).size();
        assertThat(responseCount).isEqualTo(ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE);
      }
    }
  }

  @Test
  @DisplayName("Periodic persistence flush runs on the 600th simulation tick and writes dirty player coordinates to Postgres")
  void testPeriodicFlushOn600thTick() {
    CharacterRecord heroRec = seedCharacter(defaultAccount.id(), 1, "PeriodicHero", TEST_ZONE_ID, 1.0f, 0f, 1.0f);

    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      int ticksElapsed = registerPlayerViaMovement(engine, harness, 950L, heroRec);

      engine.enqueueMovement(harness.ctx(), 950L, heroRec.characterId(),
        new PlayerMovementRequest(2.0f, 0f, 1.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
      engine.tick();
      ticksElapsed++;

      for (int i = ticksElapsed; i < 599; i++) {
        engine.tick();
      }
      assertThat(charRepo.findById(heroRec.characterId()).orElseThrow().posX()).isEqualTo(1.0f);

      engine.tick(); // 600th tick triggers periodic flush
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() ->
        assertThat(charRepo.findById(heroRec.characterId()).orElseThrow().posX()).isEqualTo(2.0f)
      );
    }
  }

  @Test
  @DisplayName("AoI spawn appearance: emits stripped slots for Aubejart/Ceraule, modelId for standard NPCs, chocobo race resolution, and player race/face/size")
  void testAoISpawnEmitsAuthenticActorAppearances() {
    AccountRecord peerAccount = PostgresTestSupport.seedAccount("zone_sim_peer");
    CharacterRecord obsRec = charRepo.save(new CharacterRecord(
      defaultAccount.id(), 0L, 1, "ObserverPlayer", (short) 1, (short) 0, (short) 1,
      (short) 0, (short) 1, (short) 0, (short) 1, (short) 10, (short) 0, (short) 0,
      TEST_ZONE_ID, 0f, 0f, 0f, 0f, 0f,
      TEST_ZONE_ID, 0f, 0f, 0f, Instant.now()
    ));
    CharacterRecord peerRec = charRepo.save(new CharacterRecord(
      peerAccount.id(), 0L, 1, "PeerElvaan", (short) 4, (short) 1, (short) 7,
      (short) 2, (short) 2, (short) 0, (short) 5, (short) 25, (short) 3, (short) 12,
      TEST_ZONE_ID, 5f, 0f, 5f, 0f, 0f,
      TEST_ZONE_ID, 5f, 0f, 5f, Instant.now()
    ));

    PostgresTestSupport.saveNpc(new NpcRecord(
      9011001L, "Ceraule", 10.0f, 0.0f, 10.0f, (short) 115,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 14,
      "equipped", (short) 3, (short) 2, 4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9011002L, "Aubejart", 12.0f, 0.0f, 12.0f, (short) 64,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 8,
      "equipped", (short) 3, (short) 8, 4124, 8220, 12316, 16412, 20508, 24576, 28672, 0, 0, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9011003L, "Well", 14.0f, 0.0f, 14.0f, (short) 64,
      TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 996, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9011004L, "Chocobo", 16.0f, 0.0f, 16.0f, (short) 0,
      TEST_ZONE_ID, "normal", 25, (short) 0, (short) 32, 0,
      "chocobo", (short) 0, (short) 34, 0, 0x2001, 0, 0, 0, 0, 0, 0, 0, true
    ));

    ZoneSimulationEngine appearanceEngine = createEngine(
      props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation()
    );

    try (var chObs = TestEmbeddedChannelUtil.createHarness();
         var chPeer = TestEmbeddedChannelUtil.createHarness()) {
      appearanceEngine.start();
      appearanceEngine.enqueueMovement(chObs.ctx(), 921L, obsRec.characterId(),
        new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
      appearanceEngine.enqueueMovement(chPeer.ctx(), 922L, peerRec.characterId(),
        new PlayerMovementRequest(5f, 0f, 5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

      Map<Long, EntitySpawnRecord> spawnsById = new HashMap<>();
      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        chObs.drain();
        spawnsById.clear();
        spawnsById.putAll(collectSpawns(chObs));
        assertThat(spawnsById).containsKeys(9011001L, 9011002L, 9011003L, 9011004L, peerRec.characterId());
      });

      ActorAppearance ceraule = spawnsById.get(9011001L).appearance();
      assertThat(ceraule.lookType()).isEqualTo(ActorLookType.EQUIPPED);
      assertThat(ceraule.raceId()).isEqualTo(3);
      assertThat(ceraule.faceId()).isEqualTo(2);
      assertThat(ceraule.head()).isEqualTo(12);
      assertThat(ceraule.body()).isEqualTo(12);
      assertThat(ceraule.hands()).isEqualTo(12);
      assertThat(ceraule.legs()).isEqualTo(12);
      assertThat(ceraule.feet()).isEqualTo(12);
      assertThat(ceraule.mainWeapon()).isEqualTo(0);
      assertThat(ceraule.subShield()).isEqualTo(0);
      assertThat(ceraule.animationSub()).isEqualTo(1);
      assertThat(ceraule.entityFlags()).isEqualTo(27);
      assertThat(ceraule.namePrefix()).isEqualTo(32);

      ActorAppearance aubejart = spawnsById.get(9011002L).appearance();
      assertThat(aubejart.lookType()).isEqualTo(ActorLookType.EQUIPPED);
      assertThat(aubejart.raceId()).isEqualTo(3);
      assertThat(aubejart.faceId()).isEqualTo(8);
      assertThat(aubejart.head()).isEqualTo(28);
      assertThat(aubejart.body()).isEqualTo(28);
      assertThat(aubejart.hands()).isEqualTo(28);
      assertThat(aubejart.legs()).isEqualTo(28);
      assertThat(aubejart.feet()).isEqualTo(28);
      assertThat(aubejart.mainWeapon()).isEqualTo(0);
      assertThat(aubejart.subShield()).isEqualTo(0);

      ActorAppearance well = spawnsById.get(9011003L).appearance();
      assertThat(well.lookType()).isEqualTo(ActorLookType.STANDARD);
      assertThat(well.modelId()).isEqualTo(996);
      assertThat(well.entityFlags()).isEqualTo(27);

      ActorAppearance chocobo = spawnsById.get(9011004L).appearance();
      assertThat(chocobo.lookType()).isEqualTo(ActorLookType.CHOCOBO);
      assertThat(chocobo.raceId()).isEqualTo(34);
      assertThat(chocobo.faceId()).isEqualTo(0);
      assertThat(chocobo.body()).isEqualTo(1);
      assertThat(chocobo.entityFlags()).isEqualTo(25);

      ActorAppearance peerPlayer = spawnsById.get(peerRec.characterId()).appearance();
      assertThat(peerPlayer).isEqualTo(ActorAppearance.forPlayer(4, 7, 2));
    } finally {
      appearanceEngine.stop();
    }
  }

  @Test
  @DisplayName("Grounded NPCs snap to CollisionMap floor on spawn while moving & 0x8000 NPCs keep raw DB height")
  void testGroundedNpcSnapsToFloorAndFloatingBit15Preserved() {
    ZoneServerProperties collisionProps = new ZoneServerProperties();
    collisionProps.setHost("127.0.0.1");
    collisionProps.setPort(9000);
    collisionProps.setZoneId(TEST_ZONE_ID);
    collisionProps.setCollisionEnabled(true);

    ZoneCollisionService svc = new ZoneCollisionService(
      collisionProps,
      zoneId -> zoneId == TEST_ZONE_ID ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
    );
    svc.init();

    PostgresTestSupport.saveNpc(new NpcRecord(
      9012001L, "Raminel", -10.0f, 0.687f, 10.0f, (short) 154,
      TEST_ZONE_ID, "normal", 4194331, (short) 4, (short) 32, 8,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 2474, true
    ));
    PostgresTestSupport.saveNpc(new NpcRecord(
      9012002L, "Moogle", 0.0f, 0.0f, 1.5f, (short) 64,
      TEST_ZONE_ID, "normal", 0, (short) 1, (short) 0, 32783,
      "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 82, true
    ));
    CharacterRecord obsRec = seedCharacter(defaultAccount.id(), 1, "FloorObserver", TEST_ZONE_ID, 0f, 2.0f, 0f);

    ZoneSimulationEngine snappedEngine = createEngine(
      collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation()
    );
    try (var observer = TestEmbeddedChannelUtil.createHarness()) {
      snappedEngine.start();
      snappedEngine.enqueueMovement(observer.ctx(), 931L, obsRec.characterId(),
        new PlayerMovementRequest(0f, 2.0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        observer.drain();
        Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
        assertThat(spawns).containsKeys(9012001L, 9012002L);
        assertThat(spawns.get(9012001L).y()).isCloseTo(2.0f, within(0.001f));
        assertThat(spawns.get(9012002L).y()).isCloseTo(0.0f, within(0.001f));
      });
    } finally {
      snappedEngine.stop();
    }
  }

  @Test
  @DisplayName("Grounded NPC retains raw DB posY when no collision map is loaded for its zone")
  void testGroundedNpcRetainsRawYWhenCollisionMapMissing() {
    ZoneServerProperties collisionProps = new ZoneServerProperties();
    collisionProps.setHost("127.0.0.1");
    collisionProps.setPort(9000);
    collisionProps.setZoneId(TEST_ZONE_ID);
    collisionProps.setCollisionEnabled(true);

    ZoneCollisionService emptyCollisionSvc = new ZoneCollisionService(collisionProps, zoneId -> Optional.empty());
    emptyCollisionSvc.init();

    PostgresTestSupport.saveNpc(new NpcRecord(
      9013001L, "Atmacite Refiner", -102.0f, 1.5f, -16.0f, (short) 64,
      TEST_ZONE_ID, "normal", 0, (short) 0, (short) 0, 8,
      "equipped", (short) 4, (short) 7, 4116, 8217, 12300, 16386, 20482, 24576, 28672, 0, 0, true
    ));
    CharacterRecord obsRec = seedCharacter(defaultAccount.id(), 1, "NoMapObserver", TEST_ZONE_ID, -100.0f, 1.5f, -16.0f);

    ZoneSimulationEngine noMapEngine = createEngine(
      collisionProps, new SpatialGrid(), charRepo, emptyCollisionSvc, new NpcPatrolSimulation()
    );
    try (var observer = TestEmbeddedChannelUtil.createHarness()) {
      noMapEngine.start();
      noMapEngine.enqueueMovement(observer.ctx(), 941L, obsRec.characterId(),
        new PlayerMovementRequest(-100.0f, 1.5f, -16.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        observer.drain();
        Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
        assertThat(spawns).containsKey(9013001L);
        assertThat(spawns.get(9013001L).y()).isCloseTo(1.5f, within(0.001f));
      });
    } finally {
      noMapEngine.stop();
    }
  }

  @Test
  @DisplayName("ZoneSimulationEngine skips patrol registration when npcPatrolsEnabled is false")
  void testSkipsZonePatrolSeedingWhenDisabled() {
    ZoneServerProperties patrolProps = new ZoneServerProperties();
    patrolProps.setHost("127.0.0.1");
    patrolProps.setPort(9000);
    patrolProps.setZoneId(230); // Real Flyway-seeded Zone 230 with Glenne (17719328L)
    patrolProps.setCollisionEnabled(false);
    patrolProps.setNpcPatrolsEnabled(false);

    CharacterRecord obsRec = seedCharacter(defaultAccount.id(), 1, "PatrolWatcher", 230, -121.5f, -2.0f, 14.5f);

    ZoneSimulationEngine patrolEngine = createEngine(
      patrolProps, new SpatialGrid(), charRepo, new ZoneCollisionService(patrolProps), new NpcPatrolSimulation()
    );
    try (var observer = TestEmbeddedChannelUtil.createHarness()) {
      patrolEngine.start();
      patrolEngine.enqueueMovement(observer.ctx(), 951L, obsRec.characterId(),
        new PlayerMovementRequest(-121.5f, -2.0f, 14.5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

      await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
        observer.drain();
        assertThat(collectSpawns(observer)).containsKey(17719328L);
      });

      for (long clientTick = 2L; clientTick <= 6L; clientTick++) {
        final long expectedTick = clientTick;
        patrolEngine.enqueueMovement(observer.ctx(), 951L, obsRec.characterId(),
          new PlayerMovementRequest(-121.5f, -2.0f, 14.5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, expectedTick));
        await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
          observer.drain();
          assertThat(collectMovementResponses(observer))
            .anySatisfy(r -> assertThat(r.clientTick()).isEqualTo(expectedTick));
        });
      }

      assertThat(collectUpdatesFor(observer, 17719328L)).isEmpty();
    } finally {
      patrolEngine.stop();
    }
  }

  @Test
  @DisplayName("Zone-line OBB entry emits ZoneTransferRequestControlMessage without clobbering DB, abort pushes player back with cooldown, and zoneTransfer disconnect skips stale DB flush")
  void testZoneLineTransferRequestAbortCooldownAndTransferDisconnectNoFlush() {
    // Load authentic V6 S. San d'Oria (230) -> N. San d'Oria (231) gate
    ZoneLineRecord gate = zoneLineRepo.findBySourceZoneId(230).stream()
      .filter(l -> l.targetZoneId() == 231)
      .findFirst()
      .orElseThrow();

    ZoneServerProperties z230Props = new ZoneServerProperties();
    z230Props.setHost("127.0.0.1");
    z230Props.setPort(9230);
    z230Props.setZoneId(230);
    z230Props.setCollisionEnabled(false);
    z230Props.setNpcPatrolsEnabled(false);

    // Spawn player just outside the OBB (in front of the gate along -Z)
    float outsideX = gate.centerX();
    float outsideY = gate.centerY();
    float outsideZ = gate.centerZ() - gate.extentZ() - 1.0f;
    CharacterRecord traveler = seedCharacter(defaultAccount.id(), 1, "ZoneTraveler", 230, outsideX, outsideY, outsideZ);

    ZoneSimulationEngine z230Engine = createEngine(
      z230Props, new SpatialGrid(), charRepo, new ZoneCollisionService(z230Props), new NpcPatrolSimulation()
    );
    try (var harness = TestEmbeddedChannelUtil.createHarness()) {
      z230Engine.start();
      // Wait for initial async character load via IDLE movement outside the OBB
      z230Engine.enqueueMovement(harness.ctx(), 960L, traveler.characterId(),
        new PlayerMovementRequest(outsideX, outsideY, outsideZ, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(collectMovementResponses(harness)).isNotEmpty();
      });
      harness.outbound().clear();

      // 1. Walk into the zone-line OBB -> emits ZoneTransferRequestControlMessage without mutating Postgres zone_id
      z230Engine.enqueueMovement(harness.ctx(), 960L, traveler.characterId(),
        new PlayerMovementRequest(gate.centerX(), gate.centerY(), gate.centerZ(), 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(harness.outbound()).anySatisfy(p -> assertThat(p).isInstanceOf(ZoneTransferRequestControlMessage.class));
      });
      ZoneTransferRequestControlMessage req = harness.outbound().stream()
        .filter(ZoneTransferRequestControlMessage.class::isInstance)
        .map(ZoneTransferRequestControlMessage.class::cast)
        .findFirst()
        .orElseThrow();
      assertThat(req.sourceZoneId()).isEqualTo(230);
      assertThat(req.targetZoneId()).isEqualTo(231);
      assertThat(req.destX()).isCloseTo(gate.destX(), within(0.01f));
      assertThat(req.destZ()).isCloseTo(gate.destZ(), within(0.01f));
      assertThat(charRepo.findById(traveler.characterId()).orElseThrow().zoneId()).isEqualTo(230);

      // 2. Abort transfer -> pushes player safely outside OBB, sends reconciled PlayerMovementResponse, and sets cooldown
      harness.outbound().clear();
      z230Engine.abortZoneTransfer(960L, traveler.characterId(), 231, "Target zone unavailable");
      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(collectMovementResponses(harness)).anySatisfy(r -> {
          assertThat(r.reconciled()).isTrue();
          assertThat(r.z()).isCloseTo(outsideZ, within(0.05f));
        });
      });

      // 3. Walking back into the OBB within 2s cooldown must NOT re-emit ZoneTransferRequestControlMessage
      harness.outbound().clear();
      z230Engine.enqueueMovement(harness.ctx(), 960L, traveler.characterId(),
        new PlayerMovementRequest(gate.centerX(), gate.centerY(), gate.centerZ(), 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 3L));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        harness.drain();
        assertThat(collectMovementResponses(harness)).anySatisfy(r -> assertThat(r.clientTick()).isEqualTo(3L));
      });
      assertThat(harness.outbound().stream().filter(ZoneTransferRequestControlMessage.class::isInstance)).isEmpty();

      // 4. Simulate World updating DB to Zone 231, then Old Zone receiving zoneTransfer=true disconnect:
      // Old Zone MUST NOT clobber Postgres back to Zone 230!
      charRepo.updatePosition(traveler.characterId(), 231, gate.destX(), gate.destY(), gate.destZ(), gate.destYaw(), 0f);
      z230Engine.removeEntityBySession(960L, true);
      // Wait for at least one tick to drain commandQueue cleanly
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        CharacterRecord persisted = charRepo.findById(traveler.characterId()).orElseThrow();
        assertThat(persisted.zoneId()).isEqualTo(231);
        assertThat(persisted.posZ()).isCloseTo(gate.destZ(), within(0.01f));
      });
    } finally {
      z230Engine.stop();
    }
    // Even after engine.stop(), Postgres must still reflect Zone 231 (not overwritten by Zone 230)
    assertThat(charRepo.findById(traveler.characterId()).orElseThrow().zoneId()).isEqualTo(231);
  }

  @Test
  @DisplayName("Physics integration: high spawns ground onto collision floor via findGroundedFloorY and 40m free-falls never rubberband")
  void testHighSpawnGroundingAndNonRubberbandedLargeDrop() {
    ZoneServerProperties colProps = new ZoneServerProperties();
    colProps.setHost("127.0.0.1");
    colProps.setPort(9000);
    colProps.setZoneId(TEST_ZONE_ID);
    colProps.setCollisionEnabled(true);

    // Flat lower floor at y = +10.0f across [-45, 45], plus a high ledge at y = -30.0f for x <= 0
    var up = new com.example.asset.geometry.Vector3f(0f, -1f, 0f);
    var flags0 = new com.example.asset.geometry.TriFlags(0);
    List<com.example.asset.geometry.CollisionTriangle> ledgeTris = List.of(
      new com.example.asset.geometry.CollisionTriangle(
        new com.example.asset.geometry.Vector3f(-45f, 10f, -45f),
        new com.example.asset.geometry.Vector3f(45f, 10f, -45f),
        new com.example.asset.geometry.Vector3f(45f, 10f, 45f),
        up, flags0, com.example.asset.geometry.TerrainType.STONE
      ),
      new com.example.asset.geometry.CollisionTriangle(
        new com.example.asset.geometry.Vector3f(-45f, 10f, -45f),
        new com.example.asset.geometry.Vector3f(45f, 10f, 45f),
        new com.example.asset.geometry.Vector3f(-45f, 10f, 45f),
        up, flags0, com.example.asset.geometry.TerrainType.STONE
      ),
      new com.example.asset.geometry.CollisionTriangle(
        new com.example.asset.geometry.Vector3f(-45f, -30f, -45f),
        new com.example.asset.geometry.Vector3f(0f, -30f, -45f),
        new com.example.asset.geometry.Vector3f(0f, -30f, 45f),
        up, flags0, com.example.asset.geometry.TerrainType.STONE
      ),
      new com.example.asset.geometry.CollisionTriangle(
        new com.example.asset.geometry.Vector3f(-45f, -30f, -45f),
        new com.example.asset.geometry.Vector3f(0f, -30f, 45f),
        new com.example.asset.geometry.Vector3f(-45f, -30f, 45f),
        up, flags0, com.example.asset.geometry.TerrainType.STONE
      )
    );
    var bbox = new com.example.asset.geometry.BoundingBox(
      new com.example.asset.geometry.Vector3f(-45f, -30f, -45f),
      new com.example.asset.geometry.Vector3f(45f, 10f, 45f)
    );
    var mesh = new com.example.asset.collision.CollisionMesh(1, ledgeTris, bbox);
    var idMat = new com.example.asset.geometry.Matrix4f();
    var obj = new com.example.asset.collision.CollisionObject(
      1, mesh, new com.example.asset.collision.CollisionTransform(1, idMat, idMat, 0, 0, null, 0, "")
    );
    var ledgeFloor = new com.example.asset.collision.CollisionMap(
      1, 1, 100, 100, 1, 1,
      new com.example.asset.collision.CollisionObjectGroup[][]{{ new com.example.asset.collision.CollisionObjectGroup(1, List.of(obj)) }}
    );
    ZoneCollisionService colSvc = new ZoneCollisionService(
      colProps,
      zoneId -> zoneId == TEST_ZONE_ID ? Optional.of(ledgeFloor) : Optional.empty()
    );
    colSvc.init();

    // 1. High-spawn grounding: character persisted 20m above the lower floor (x=10, y=-10) settles onto y=+10.0 on registration
    CharacterRecord highSpawner = seedCharacter(defaultAccount.id(), 1, "HighSpawner", TEST_ZONE_ID, 10.0f, -10.0f, 0.0f);
    // 2. Large drop runner: starts grounded on the -30.0f ledge at x=-1.0, walks off to x=+2.0 and falls 40m to y=+10.0f
    CharacterRecord cliffDiver = seedCharacter(defaultAccount.id(), 1, "CliffDiver", TEST_ZONE_ID, -1.0f, -30.0f, 0.0f);

    ZoneSimulationEngine physicsEngine = createEngine(
      colProps, new SpatialGrid(), charRepo, colSvc, new NpcPatrolSimulation()
    );
    try (var spawnHarness = TestEmbeddedChannelUtil.createHarness();
         var dropHarness = TestEmbeddedChannelUtil.createHarness()) {

      // Verify high spawn grounds onto +10.0f floor immediately upon first movement registration
      physicsEngine.enqueueMovement(spawnHarness.ctx(), 970L, highSpawner.characterId(),
        new PlayerMovementRequest(10.0f, 10.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        physicsEngine.tick();
        List<PlayerMovementResponse> resps = collectMovementResponses(spawnHarness);
        assertThat(resps).isNotEmpty();
        assertThat(resps.get(0).y()).isCloseTo(10.0f, within(0.01f));
        assertThat(resps.get(0).reconciled()).isFalse();
      });

      // Register CliffDiver on the -30.0f ledge
      registerPlayerViaMovement(physicsEngine, dropHarness, 971L, cliffDiver);
      dropHarness.outbound().clear();

      // Walk off the ledge (x = +1.0) and fall 40m (+Y = Down) across 20Hz ticks at realistic gravity acceleration
      float curX = 1.0f;
      float curY = -30.0f;
      float vy = 0.0f;
      long clientTick = 2L;
      while (curY < 10.0f) {
        vy = Math.min(50.0f, vy + 20.0f * 0.05f);
        float nextY = Math.min(10.0f, curY + vy * 0.05f);
        boolean landed = nextY >= 10.0f;
        float sendVy = landed ? 0.0f : vy;
        int flags = landed ? MovementFlags.IDLE : MovementFlags.FALLING;
        // Compensate for server's 50ms delay-lead prediction when mid-air so predY stays above floor
        float sendY = landed ? 10.0f : Math.min(9.9f, nextY);
        physicsEngine.enqueueMovement(dropHarness.ctx(), 971L, cliffDiver.characterId(),
          new PlayerMovementRequest(curX, sendY, 0.0f, 0f, sendVy, 0f, 0f, 0f, flags, clientTick++));
        physicsEngine.tick();
        curY = nextY;
      }

      List<PlayerMovementResponse> dropResponses = collectMovementResponses(dropHarness);
      assertThat(dropResponses.size()).isGreaterThan(30);
      // Every mid-air tick must descend monotonically without upward rubberbanding;
      // only the ground-contact clamp at y=+10.0f may reconcile
      float prevY = -30.0f;
      int midAirAcceptedTicks = 0;
      for (int i = 0; i < dropResponses.size(); i++) {
        PlayerMovementResponse r = dropResponses.get(i);
        assertThat(r.y())
          .as("Drop tick %d must descend monotonically without rubberbanding upward", i)
          .isGreaterThanOrEqualTo(prevY - 1e-4f);
        if (r.y() < 9.95f) {
          assertThat(r.reconciled())
            .as("Mid-air drop tick %d at y=%.2f must not rubberband", i, r.y())
            .isFalse();
          midAirAcceptedTicks++;
        }
        prevY = r.y();
      }
      assertThat(midAirAcceptedTicks).isGreaterThan(30);
      PlayerMovementResponse landing = dropResponses.get(dropResponses.size() - 1);
      assertThat(landing.y()).isCloseTo(10.0f, within(0.01f));
    } finally {
      physicsEngine.stop();
    }
  }

  private ZoneSimulationEngine createEngine(
      ZoneServerProperties engineProps,
      SpatialGrid grid,
      CharacterRepository repo,
      ZoneCollisionService colService,
      NpcPatrolSimulation patrolSim) {
    return new ZoneSimulationEngine(
      engineProps,
      grid,
      repo,
      zoneLineRepo,
      dispatcher,
      colService,
      patrolSim,
      npcRepo,
      null
    );
  }

  private CharacterRecord seedCharacter(long accountId, int worldId, String name, int zoneId, float x, float y, float z) {
    return charRepo.save(new CharacterRecord(
      accountId, 0L, worldId, name, (short) 1, (short) 0, (short) 1,
      (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
      zoneId, x, y, z, 0.0f, 0.0f,
      zoneId, x, y, z, Instant.now()
    ));
  }

  private int registerPlayerViaMovement(
      ZoneSimulationEngine targetEngine,
      TestEmbeddedChannelUtil.ChannelHarness harness,
      long sessionId,
      CharacterRecord rec) {
    targetEngine.enqueueMovement(
      harness.ctx(), sessionId, rec.characterId(),
      new PlayerMovementRequest(rec.posX(), rec.posY(), rec.posZ(), 0f, 0f, 0f, rec.rotYaw(), rec.rotPitch(), MovementFlags.IDLE, 1L)
    );
    AtomicInteger ticks = new AtomicInteger(0);
    await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
      targetEngine.tick();
      ticks.incrementAndGet();
      assertThat(collectMovementResponses(harness))
        .anySatisfy(r -> assertThat(r.characterId()).isEqualTo(rec.characterId()));
    });
    return ticks.get();
  }

  private static List<PlayerMovementResponse> collectMovementResponses(TestEmbeddedChannelUtil.ChannelHarness harness) {
    return harness.outbound().stream()
      .filter(PlayerMovementResponse.class::isInstance)
      .map(PlayerMovementResponse.class::cast)
      .toList();
  }

  private static Map<Long, EntitySpawnRecord> collectSpawns(TestEmbeddedChannelUtil.ChannelHarness harness) {
    Map<Long, EntitySpawnRecord> spawns = new HashMap<>();
    for (Object pkt : harness.outbound()) {
      if (pkt instanceof ZoneStateDeltaMessage delta) {
        for (EntitySpawnRecord spawn : delta.spawns()) {
          spawns.put(spawn.characterId(), spawn);
        }
      }
    }
    return spawns;
  }

  private static List<EntityMovementUpdate> collectUpdatesFor(TestEmbeddedChannelUtil.ChannelHarness harness, long characterId) {
    List<EntityMovementUpdate> updates = new ArrayList<>();
    for (Object pkt : harness.outbound()) {
      if (pkt instanceof ZoneStateDeltaMessage delta) {
        for (EntityMovementUpdate update : delta.updates()) {
          if (update.characterId() == characterId) {
            updates.add(update);
          }
        }
      }
    }
    return updates;
  }
}

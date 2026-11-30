package com.example.zone.engine;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.protocol.MovementFlags;
import com.example.common.protocol.ProtocolConstants;
import com.example.config.ZoneServerProperties;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.CharacterStateSnapshot;
import com.example.server.entity.NpcRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.NpcJdbcRepository;
import com.example.server.repository.ZoneLineJdbcRepository;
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
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

class ZoneSimulationEngineTest {

    private ZoneServerProperties props;
    private SpatialGrid spatialGrid;
    private TestCharacterRepository charRepo;
    private ZoneLineJdbcRepository zoneLineRepo;
    private TestTaskDispatcher dispatcher;
    private ZoneCollisionService collisionService;
    private ZoneSimulationEngine engine;

    static class TestCharacterRepository extends CharacterRepository {
        final Map<Long, CharacterRecord> records = new ConcurrentHashMap<>();
        final List<List<CharacterStateSnapshot>> flushedBatches = new CopyOnWriteArrayList<>();

        TestCharacterRepository() {
            super(null);
        }

        @Override
        public Optional<CharacterRecord> findById(long id) {
            return Optional.ofNullable(records.get(id));
        }

        @Override
        public void flushStateBatch(Collection<CharacterStateSnapshot> snapshots) {
            if (snapshots != null && !snapshots.isEmpty()) {
                flushedBatches.add(new ArrayList<>(snapshots));
            }
        }

        @Override
        public void updatePosition(long characterId, int zoneId, float posX, float posY, float posZ, float rotYaw, float rotPitch) {
            CharacterRecord existing = records.get(characterId);
            if (existing != null) {
                records.put(characterId, new CharacterRecord(
                    existing.accountId(),
                    characterId,
                    existing.worldId(),
                    existing.name(),
                    existing.raceId(),
                    existing.gender(),
                    existing.faceId(),
                    existing.hairId(),
                    existing.sizeId(),
                    existing.nationId(),
                    existing.mainJobId(),
                    existing.mainJobLevel(),
                    existing.subJobId(),
                    existing.subJobLevel(),
                    zoneId,
                    posX,
                    posY,
                    posZ,
                    rotYaw,
                    rotPitch,
                    existing.hpZoneId(),
                    existing.hpPosX(),
                    existing.hpPosY(),
                    existing.hpPosZ(),
                    existing.lastSavedAt()
                ));
            }
        }
    }

    static class TestTaskDispatcher extends VirtualThreadTaskDispatcher {
        final AtomicInteger taskCount = new AtomicInteger(0);

        @Override
        public void dispatch(Runnable task) {
            taskCount.incrementAndGet();
            super.dispatch(task);
        }
    }

    @BeforeEach
    void setUp() {
        props = new ZoneServerProperties();
        props.setHost("127.0.0.1");
        props.setPort(9000);
        props.setZoneId(230); // South San d'Oria
        props.setCollisionEnabled(false);

        spatialGrid = new SpatialGrid();
        charRepo = new TestCharacterRepository();
        zoneLineRepo = zoneLineRepoReturning(List.of());
        dispatcher = new TestTaskDispatcher();
        collisionService = new ZoneCollisionService(props);
        engine = createEngine(props, spatialGrid, charRepo, collisionService, new NpcPatrolSimulation(), null);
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
    @DisplayName("Town NPCs (including patrolling NPCs) are spawned and excluded from database persistence, and cutscene_only NPCs are skipped")
    void testNpcExcludedFromPersistence() {
        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                new NpcRecord(
                        17719297L, "Ceraule",
                        -86.077f, 1.999f, -34.793f, (short) 115,
                        230, "normal", 27, (short) 1, (short) 32, (short) 14,
                        "equipped", (short) 3, (short) 2,
                        4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true
                ),
                // Retail patrolling NPC in Zone 230 from ZonePatrolCatalog
                new NpcRecord(
                        17719340L, "Glenne",
                        -121.512833f, -2.0f, 14.492509f, (short) 64,
                        230, "normal", 0, (short) 0, (short) 0, (short) 8,
                        "equipped", (short) 2, (short) 4,
                        4096, 8200, 12296, 16392, 20488, 24576, 28672, 0, 0, true
                ),
                new NpcRecord(
                        17719999L, "CutscenePhantom",
                        -90.0f, 1.0f, -20.0f, (short) 0,
                        230, "cutscene_only", 0, (short) 0, (short) 0, (short) 0,
                        null, (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                )
        ));
        charRepo.records.put(1001L, characterRecord(1001L, 1, "Observer", 230, -90.0f, 0.0f, -20.0f));

        ZoneSimulationEngine engineWithNpcs = createEngine(
                props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation(), npcRepo
        );

        try (var observer = TestEmbeddedChannelUtil.createHarness()) {
            engineWithNpcs.start();
            engineWithNpcs.enqueueMovement(
                    observer.ctx(), 101L, 1001L,
                    new PlayerMovementRequest(-90.0f, 0.0f, -20.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
            );

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                observer.drain();
                Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
                assertThat(spawns).containsKeys(17719297L, 17719340L);
                assertThat(spawns).doesNotContainKey(17719999L);

                List<EntityMovementUpdate> glenneUpdates = collectUpdatesFor(observer, 17719340L);
                assertThat(glenneUpdates).isNotEmpty();
            });
        } finally {
            engineWithNpcs.stop();
        }

        // Only the player observer (1001L) may be flushed on stop; town and patrolling NPCs are excluded
        List<Long> persistedIds = charRepo.flushedBatches.stream()
                .flatMap(Collection::stream)
                .map(CharacterStateSnapshot::characterId)
                .toList();
        assertThat(persistedIds).containsOnly(1001L);
        assertThat(persistedIds).doesNotContain(17719297L, 17719340L, 17719999L);
    }

    @Test
    @DisplayName("LSB Spawn Filter: authentic NPC loading broadcasts valid actors via AoI and skips doors, ships, status_4, blanks, zero-model standard, and cutscene_only")
    void testLoadAuthenticNpcsAppliesNpcSpawnFilter() {
        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                // Valid: equipped normal NPC (cell -2,-1)
                new NpcRecord(
                        17719297L, "Ceraule",
                        -86.077f, 1.999f, -34.793f, (short) 115,
                        230, "normal", 27, (short) 1, (short) 32, (short) 14,
                        "equipped", (short) 3, (short) 2,
                        4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true
                ),
                // Valid: standard normal NPC with modelId > 0 (cell -1,0)
                new NpcRecord(
                        17719481L, "Well",
                        -25.189f, -2.000f, 39.299f, (short) 64,
                        230, "normal", 27, (short) 1, (short) 32, (short) 1,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 996, true
                ),
                // Valid: chocobo normal NPC (cell 0,-3)
                new NpcRecord(
                        17719401L, "Chocobo",
                        9.956f, -3.000f, -110.892f, (short) 0,
                        230, "normal", 27, (short) 1, (short) 32, (short) 1,
                        "chocobo", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                ),
                // Skipped: door look_type (cell 0,0)
                new NpcRecord(
                        17719501L, "_6r0",
                        12.0f, 0.0f, 15.0f, (short) 0,
                        230, "normal", 4099, (short) 0, (short) 0, (short) 0,
                        "door", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                ),
                // Skipped: ship look_type (cell 0,0)
                new NpcRecord(
                        17719502L, "Ship_Trigger",
                        0.0f, 0.0f, 0.0f, (short) 0,
                        230, "normal", 0, (short) 0, (short) 0, (short) 0,
                        "ship", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                ),
                // Skipped: status_4 (cell 0,0)
                new NpcRecord(
                        17719503L, "HiddenEventNpc",
                        5.0f, 0.0f, 5.0f, (short) 0,
                        230, "status_4", 27, (short) 0, (short) 32, (short) 0,
                        "equipped", (short) 1, (short) 1,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                ),
                // Skipped: blank trigger name (cell 0,0)
                new NpcRecord(
                        17719504L, "blank",
                        0.0f, 0.0f, 0.0f, (short) 0,
                        230, "normal", 2327, (short) 0, (short) 32, (short) 0,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 963, false
                ),
                // Skipped: cutscene_only (cell 0,0)
                new NpcRecord(
                        17719505L, "CutsceneActor",
                        1.0f, 0.0f, 1.0f, (short) 0,
                        230, "cutscene_only", 27, (short) 0, (short) 32, (short) 0,
                        "equipped", (short) 1, (short) 1,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                ),
                // Skipped: standard with modelId=0 (cell 0,0)
                new NpcRecord(
                        17719506L, "UnmodeledTrigger",
                        2.0f, 0.0f, 2.0f, (short) 0,
                        230, "normal", 27, (short) 0, (short) 32, (short) 0,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false
                )
        ));

        charRepo.records.put(2001L, characterRecord(2001L, 1, "ObsNorth", 230, -25.0f, 0.0f, 0.0f));
        charRepo.records.put(2002L, characterRecord(2002L, 1, "ObsSouth", 230, 0.0f, 0.0f, -100.0f));

        ZoneSimulationEngine filteredEngine = createEngine(
                props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation(), npcRepo
        );

        try (var obsNorth = TestEmbeddedChannelUtil.createHarness();
             var obsSouth = TestEmbeddedChannelUtil.createHarness()) {
            filteredEngine.start();
            filteredEngine.enqueueMovement(
                    obsNorth.ctx(), 201L, 2001L,
                    new PlayerMovementRequest(-25.0f, 0.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
            );
            filteredEngine.enqueueMovement(
                    obsSouth.ctx(), 202L, 2002L,
                    new PlayerMovementRequest(0.0f, 0.0f, -100.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
            );

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                obsNorth.drain();
                obsSouth.drain();
                Map<Long, EntitySpawnRecord> northSpawns = collectSpawns(obsNorth);
                Map<Long, EntitySpawnRecord> southSpawns = collectSpawns(obsSouth);

                assertThat(northSpawns).containsKeys(17719297L, 17719481L);
                assertThat(northSpawns).doesNotContainKeys(
                        17719501L, 17719502L, 17719503L, 17719504L, 17719505L, 17719506L
                );
                assertThat(southSpawns).containsKey(17719401L);
            });
        } finally {
            filteredEngine.stop();
        }
    }

    @Test
    @DisplayName("Non-blocking first-movement registration: deduplicates async DB loads via commandQueue without stalling tick")
    void testNonBlockingFirstMovementRegistration() throws Exception {
        CountDownLatch dbStarted = new CountDownLatch(1);
        CountDownLatch dbRelease = new CountDownLatch(1);
        AtomicInteger findByIdCalls = new AtomicInteger(0);

        TestCharacterRepository slowRepo = new TestCharacterRepository() {
            @Override
            public Optional<CharacterRecord> findById(long id) {
                if (id == 4001L) {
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

        CharacterRecord walkerRecord = characterRecord(4001L, 1, "AsyncWalker", 230, 10.0f, 0.0f, 10.0f);
        CharacterRecord loadedRecord = characterRecord(4002L, 1, "AlreadyLoaded", 230, 20.0f, 0.0f, 20.0f);
        slowRepo.records.put(4001L, walkerRecord);
        slowRepo.records.put(4002L, loadedRecord);

        VirtualThreadTaskDispatcher asyncDispatcher = new VirtualThreadTaskDispatcher();
        ZoneSimulationEngine asyncEngine = createEngine(
                props, spatialGrid, slowRepo, collisionService, new NpcPatrolSimulation(), null, asyncDispatcher
        );

        try (var h1 = TestEmbeddedChannelUtil.createHarness();
             var h2 = TestEmbeddedChannelUtil.createHarness()) {
            // Pre-register player 4002 via real movement + async load, leave player 4001 unregistered
            registerPlayerViaMovement(asyncEngine, h2, 2002L, 4002L, loadedRecord);
            h2.outbound().clear();

            // Send two rapid movements for unregistered 4001 AND one for registered 4002
            asyncEngine.enqueueMovement(h1.ctx(), 2001L, 4001L, new PlayerMovementRequest(10.5f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 1L));
            asyncEngine.enqueueMovement(h1.ctx(), 2001L, 4001L, new PlayerMovementRequest(11.0f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
            asyncEngine.enqueueMovement(h2.ctx(), 2002L, 4002L, new PlayerMovementRequest(20.5f, 0f, 20f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));

            // tick() must return without blocking on slowRepo.findById(4001L) (which stays latched for 5s)
            long startNs = System.nanoTime();
            asyncEngine.tick();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            assertThat(elapsedMs).isLessThan(2000L);
            assertThat(dbRelease.getCount()).isEqualTo(1L);

            // Registered player 4002 was still processed immediately
            assertThat(h2.outbound()).anySatisfy(p -> {
                assertThat(p).isInstanceOf(PlayerMovementResponse.class);
                assertThat(((PlayerMovementResponse) p).x()).isEqualTo(20.5f);
            });

            // Async DB load triggered exactly once (deduplicated via pendingLoads); 4001 has not responded yet
            assertThat(dbStarted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(findByIdCalls.get()).isEqualTo(1);
            assertThat(h1.outbound()).isEmpty();

            // Release DB load and await commandQueue completion + deferred replay on tick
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
    @DisplayName("Stationary quietude: AoI delta broadcasts cease when idle while persistence writes still flush dirty state on stop")
    void testStationaryQuietudeClearsNetworkDirty() {
        CharacterRecord observerRec = characterRecord(5001L, 1, "Observer", 230, 0f, 0f, 0f);
        CharacterRecord neighborRec = characterRecord(5002L, 1, "Neighbor", 230, 5f, 0f, 0f);
        charRepo.records.put(5001L, observerRec);
        charRepo.records.put(5002L, neighborRec);

        try (var h1 = TestEmbeddedChannelUtil.createHarness();
             var h2 = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(engine, h1, 501L, 5001L, observerRec);
            registerPlayerViaMovement(engine, h2, 502L, 5002L, neighborRec);

            // Observer should have received exactly 1 spawn delta for Neighbor
            List<ZoneStateDeltaMessage> initialDeltas = h1.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();
            assertThat(initialDeltas).hasSize(1);
            assertThat(initialDeltas.get(0).spawns()).extracting(EntitySpawnRecord::characterId).containsExactly(5002L);

            // Subsequent 20 stationary ticks must emit zero redundant AoI deltas
            h1.outbound().clear();
            for (int i = 0; i < 20; i++) {
                engine.tick();
            }
            assertThat(h1.outbound().stream().filter(ZoneStateDeltaMessage.class::isInstance)).isEmpty();

            // Neighbor moves once -> single update broadcast, then quiet again
            engine.enqueueMovement(h2.ctx(), 502L, 5002L, new PlayerMovementRequest(5.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
            engine.tick();

            List<ZoneStateDeltaMessage> moveDeltas = h1.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();
            assertThat(moveDeltas).hasSize(1);
            assertThat(moveDeltas.get(0).updates()).hasSize(1);
            assertThat(moveDeltas.get(0).updates().get(0).characterId()).isEqualTo(5002L);
            assertThat(moveDeltas.get(0).updates().get(0).x()).isEqualTo(5.5f);

            h1.outbound().clear();
            for (int i = 0; i < 10; i++) {
                engine.tick();
            }
            assertThat(h1.outbound().stream().filter(ZoneStateDeltaMessage.class::isInstance)).isEmpty();
        }

        // Stopping engine persists dirty entities with Neighbor's latest coordinates
        engine.stop();
        List<CharacterStateSnapshot> persisted = charRepo.flushedBatches.stream()
                .flatMap(Collection::stream)
                .toList();
        assertThat(persisted).anySatisfy(snap -> {
            assertThat(snap.characterId()).isEqualTo(5002L);
            assertThat(snap.posX()).isEqualTo(5.5f);
        });
    }

    @Test
    @DisplayName("AoI chunking: 260 nearby entities chunked under MAX_PAYLOAD_SIZE (16 KB) for both spawns and updates")
    void testAoIChunkingOver250EntitiesUnderMaxPayload() {
        CharacterRecord observerRec = characterRecord(6000L, 1, "CrowdObserver", 230, 0f, 0f, 0f);
        charRepo.records.put(6000L, observerRec);

        List<TestEmbeddedChannelUtil.ChannelHarness> peerHarnesses = new ArrayList<>(260);
        try (var observerHarness = TestEmbeddedChannelUtil.createHarness()) {
            // 1. Register 260 peer players first so all 260 are active before observer joins
            for (int i = 1; i <= 260; i++) {
                long charId = 90000L + i;
                float px = (i % 20) * 0.5f;
                float pz = (i / 20) * 0.5f;
                charRepo.records.put(charId, characterRecord(charId, 1, "Citizen_" + i + "_WithLongName", 230, px, 0f, pz));
                TestEmbeddedChannelUtil.ChannelHarness peerHarness = TestEmbeddedChannelUtil.createHarness();
                peerHarnesses.add(peerHarness);
                engine.enqueueMovement(
                        peerHarness.ctx(), 6000L + i, charId,
                        new PlayerMovementRequest(px, 0f, pz, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L)
                );
            }

            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
                engine.tick();
                for (TestEmbeddedChannelUtil.ChannelHarness peerHarness : peerHarnesses) {
                    assertThat(collectMovementResponses(peerHarness)).isNotEmpty();
                }
            });

            // 2. Observer joins and receives all 260 spawns chunked under MAX_PAYLOAD_SIZE
            registerPlayerViaMovement(engine, observerHarness, 600L, 6000L, observerRec);

            List<ZoneStateDeltaMessage> spawnDeltas = observerHarness.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();

            assertThat(spawnDeltas.size()).isGreaterThanOrEqualTo(9); // ceil(260 / 30) = 9
            Set<Long> spawnedIds = new HashSet<>();
            for (ZoneStateDeltaMessage delta : spawnDeltas) {
                assertThat(delta.spawns().size()).isLessThanOrEqualTo(ZoneSimulationEngine.MAX_SPAWNS_PER_DELTA);
                byte[] serialized = ForySerializationProvider.get().serialize(delta);
                assertThat(serialized.length).isLessThan(ProtocolConstants.MAX_PAYLOAD_SIZE);
                delta.spawns().forEach(s -> spawnedIds.add(s.characterId()));
            }
            assertThat(spawnedIds).hasSize(260);

            // 3. Move all 260 peers in a single tick and verify update chunking & payload size
            observerHarness.outbound().clear();
            for (int i = 1; i <= 260; i++) {
                long charId = 90000L + i;
                float px = (i % 20) * 0.5f + 0.5f;
                float pz = (i / 20) * 0.5f;
                engine.enqueueMovement(
                        peerHarnesses.get(i - 1).ctx(), 6000L + i, charId,
                        new PlayerMovementRequest(px, 0f, pz, 1.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 2L)
                );
            }
            engine.tick();

            List<ZoneStateDeltaMessage> updateDeltas = observerHarness.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();
            assertThat(updateDeltas.size()).isGreaterThanOrEqualTo(5); // ceil(260 / 60) = 5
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
        CharacterRecord targetRec = characterRecord(7001L, 1, "AntiCheatTarget", 230, 10.0f, 0.0f, 10.0f);
        charRepo.records.put(7001L, targetRec);

        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(engine, harness, 701L, 7001L, targetRec);
            harness.outbound().clear();

            // 1. Valid baseline movement to establish known authoritative velocity
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    10.5f, 0f, 10f, 2.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 2L));
            engine.tick();

            PlayerMovementResponse baselineResp = collectMovementResponses(harness).get(0);
            float authX = baselineResp.x();
            float authVx = baselineResp.vx();
            assertThat(authX).isCloseTo(10.6f, within(0.01f));
            assertThat(authVx).isEqualTo(2.0f);

            // 2. Non-finite coordinates/velocity rejected immediately with authoritative pos & reconciled=true
            harness.outbound().clear();
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    Float.NaN, 0f, 10f, 5f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 3L));
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    11f, Float.POSITIVE_INFINITY, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 4L));
            engine.tick();

            List<PlayerMovementResponse> nanResponses = collectMovementResponses(harness);
            assertThat(nanResponses).hasSize(2);
            assertThat(nanResponses).allSatisfy(r -> {
                assertThat(r.reconciled()).isTrue();
                assertThat(r.x()).isEqualTo(authX);
                assertThat(r.vx()).isEqualTo(authVx);
            });

            // 3. Velocity vector > MAX_SPEED_UNITS_PER_SEC clamped before prediction
            harness.outbound().clear();
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    authX, 0f, 10f, 5000.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 5L));
            engine.tick();

            PlayerMovementResponse clampedResp = collectMovementResponses(harness).get(0);
            assertThat(clampedResp.reconciled()).isFalse();
            assertThat(clampedResp.vx()).isEqualTo(ZoneSimulationEngine.MAX_SPEED_UNITS_PER_SEC);
            assertThat(clampedResp.x()).isCloseTo(authX + ZoneSimulationEngine.MAX_SPEED_UNITS_PER_SEC * 0.05f,
                    within(0.01f));

            // 4. Multiple packets within the SAME 50ms tick cannot bypass MAX_DISTANCE_PER_TICK (2.5m)
            harness.outbound().clear();
            float beforeBurstX = clampedResp.x();
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    beforeBurstX + 1.8f, 0f, 10f, 1.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 6L));
            engine.enqueueMovement(harness.ctx(), 701L, 7001L, new PlayerMovementRequest(
                    beforeBurstX + 3.6f, 0f, 10f, 99.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 7L));
            engine.tick();

            List<PlayerMovementResponse> burstResponses = collectMovementResponses(harness);
            assertThat(burstResponses).hasSize(2);
            assertThat(burstResponses.get(0).reconciled()).isFalse();
            assertThat(burstResponses.get(1).reconciled()).isTrue();
            // Position stays at first move and vx is NOT overwritten by the reconciled second packet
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
        collisionProps.setZoneId(230);
        collisionProps.setCollisionEnabled(true);

        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == 230 ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
        );
        svc.init();

        CharacterRecord jumperRec = characterRecord(7101L, 1, "Jumper", 230, 10.0f, 2.0f, 10.0f);
        charRepo.records.put(7101L, jumperRec);

        ZoneSimulationEngine colEngine = createEngine(
                collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation(), null
        );
        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(colEngine, harness, 711L, 7101L, jumperRec);

            // Tick 1: jump 2.0m above floor (y = 0.0f in -Y=Up, within MAX_DISTANCE_PER_TICK and maxJumpHeight=3.5m)
            colEngine.enqueueMovement(harness.ctx(), 711L, 7101L, new PlayerMovementRequest(
                    10.0f, 0.0f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 2L));
            colEngine.tick();

            // Tick 2: ascend another 2.2m (y = -2.2f -> 4.2m above floorY=2.0f > 3.5m limit)
            harness.outbound().clear();
            colEngine.enqueueMovement(harness.ctx(), 711L, 7101L, new PlayerMovementRequest(
                    10.0f, -2.2f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 3L));
            colEngine.tick();

            PlayerMovementResponse clamped = collectMovementResponses(harness).get(0);
            float expectedClampedY = 2.0f - collisionProps.getMaxJumpHeight();
            assertThat(clamped.reconciled()).isTrue();
            assertThat(clamped.y()).isCloseTo(expectedClampedY, within(0.001f));
        } finally {
            colEngine.stop();
        }

        List<CharacterStateSnapshot> persisted = charRepo.flushedBatches.stream()
                .flatMap(Collection::stream)
                .filter(s -> s.characterId() == 7101L)
                .toList();
        assertThat(persisted).hasSize(1);
        assertThat(persisted.get(0).posY()).isCloseTo(2.0f - collisionProps.getMaxJumpHeight(), within(0.001f));
    }

    @Test
    @DisplayName("Single-tick vertical teleport exceeding MAX_DISTANCE_PER_TICK reconciles back to authoritative ground height")
    void testSingleTickVerticalTeleportReconcilesToGround() {
        ZoneServerProperties collisionProps = new ZoneServerProperties();
        collisionProps.setHost("127.0.0.1");
        collisionProps.setPort(9000);
        collisionProps.setZoneId(230);
        collisionProps.setCollisionEnabled(true);

        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == 230 ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
        );
        svc.init();

        CharacterRecord teleporterRec = characterRecord(7102L, 1, "Teleporter", 230, 10.0f, 2.0f, 10.0f);
        charRepo.records.put(7102L, teleporterRec);

        ZoneSimulationEngine colEngine = createEngine(
                collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation(), null
        );
        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(colEngine, harness, 712L, 7102L, teleporterRec);

            harness.outbound().clear();
            colEngine.enqueueMovement(harness.ctx(), 712L, 7102L, new PlayerMovementRequest(
                    10.0f, -40.0f, 10.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.JUMP, 2L));
            colEngine.tick();

            PlayerMovementResponse rejected = collectMovementResponses(harness).get(0);
            assertThat(rejected.reconciled()).isTrue();
            assertThat(rejected.y()).isEqualTo(2.0f);
        } finally {
            colEngine.stop();
        }

        List<CharacterStateSnapshot> persisted = charRepo.flushedBatches.stream()
                .flatMap(Collection::stream)
                .filter(s -> s.characterId() == 7102L)
                .toList();
        assertThat(persisted).hasSize(1);
        assertThat(persisted.get(0).posY()).isEqualTo(2.0f);
    }

    @Test
    @DisplayName("Actor model safety: removeEntityBySession routes via commandQueue (despawning & flushing on tick) and movementQueue enforces 4096 cap")
    void testCommandQueueDisconnectAndMovementQueueCap() {
        CharacterRecord disconnectRec = characterRecord(9101L, 1, "DisconnectHero", 230, 1.0f, 0f, 1.0f);
        CharacterRecord observerRec = characterRecord(9103L, 1, "WatcherHero", 230, 2.0f, 0f, 1.0f);
        CharacterRecord floodRec = characterRecord(9102L, 1, "FloodHero", 230, 0f, 0f, 0f);
        charRepo.records.put(9101L, disconnectRec);
        charRepo.records.put(9103L, observerRec);
        charRepo.records.put(9102L, floodRec);

        try (var harness = TestEmbeddedChannelUtil.createHarness();
             var watcher = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(engine, harness, 911L, 9101L, disconnectRec);
            registerPlayerViaMovement(engine, watcher, 913L, 9103L, observerRec);
            watcher.outbound().clear();

            // Calling removeEntityBySession must NOT despawn or flush until tick() drains commandQueue
            engine.removeEntityBySession(911L);
            assertThat(charRepo.flushedBatches).isEmpty();
            assertThat(watcher.outbound()).isEmpty();

            engine.tick();
            List<ZoneStateDeltaMessage> despawnDeltas = watcher.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();
            assertThat(despawnDeltas).hasSize(1);
            assertThat(despawnDeltas.get(0).despawns()).containsExactly(9101L);

            await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
                assertThat(charRepo.flushedBatches).hasSize(1);
                assertThat(charRepo.flushedBatches.get(0).get(0).characterId()).isEqualTo(9101L);
            });

            // Movement queue cap: enqueue 4200 movements and verify excess is dropped cleanly
            try (var floodHarness = TestEmbeddedChannelUtil.createHarness()) {
                registerPlayerViaMovement(engine, floodHarness, 912L, 9102L, floodRec);

                PlayerMovementRequest req = new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 2L);
                for (int i = 0; i < ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE + 100; i++) {
                    engine.enqueueMovement(floodHarness.ctx(), 912L, 9102L, req);
                }
                floodHarness.outbound().clear();
                engine.tick();
                long responseCount = collectMovementResponses(floodHarness).size();
                assertThat(responseCount).isEqualTo(ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE);
            }
        }
    }

    @Test
    @DisplayName("Periodic persistence flush runs on the 600th simulation tick and writes dirty player coordinates")
    void testPeriodicFlushOn600thTick() {
        CharacterRecord heroRec = characterRecord(9150L, 1, "PeriodicHero", 230, 1.0f, 0f, 1.0f);
        charRepo.records.put(9150L, heroRec);

        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            int ticksElapsed = registerPlayerViaMovement(engine, harness, 950L, 9150L, heroRec);

            engine.enqueueMovement(harness.ctx(), 950L, 9150L,
                    new PlayerMovementRequest(2.0f, 0f, 1.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
            engine.tick();
            ticksElapsed++;

            for (int i = ticksElapsed; i < 599; i++) {
                engine.tick();
            }
            assertThat(charRepo.flushedBatches).isEmpty();

            engine.tick(); // 600th tick triggers periodic flush
            await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
                assertThat(charRepo.flushedBatches).hasSize(1);
                CharacterStateSnapshot snap = charRepo.flushedBatches.get(0).get(0);
                assertThat(snap.characterId()).isEqualTo(9150L);
                assertThat(snap.posX()).isEqualTo(2.0f);
            });
        }
    }

    @Test
    @DisplayName("AoI spawn appearance: emits stripped slots for Aubejart/Ceraule, modelId for standard NPCs, chocobo race resolution, and player race/face/size")
    void testAoISpawnEmitsAuthenticActorAppearances() {
        charRepo.records.put(9201L, new CharacterRecord(
                1L, 9201L, 1, "ObserverPlayer", (short) 1, (short) 0, (short) 1,
                (short) 0, (short) 1, (short) 0, (short) 1, (short) 10, (short) 0, (short) 0,
                230, 0f, 0f, 0f, 0f, 0f,
                230, 0f, 0f, 0f, Instant.now()
        ));
        charRepo.records.put(9202L, new CharacterRecord(
                2L, 9202L, 1, "PeerElvaan", (short) 4, (short) 1, (short) 7,
                (short) 2, (short) 2, (short) 0, (short) 5, (short) 25, (short) 3, (short) 12,
                230, 5f, 0f, 5f, 0f, 0f,
                230, 5f, 0f, 5f, Instant.now()
        ));

        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                new NpcRecord(
                        17719297L, "Ceraule",
                        10.0f, 0.0f, 10.0f, (short) 115,
                        230, "normal", 27, (short) 1, (short) 32, (short) 14,
                        "equipped", (short) 3, (short) 2,
                        4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true
                ),
                new NpcRecord(
                        17719298L, "Aubejart",
                        12.0f, 0.0f, 12.0f, (short) 64,
                        230, "normal", 27, (short) 1, (short) 32, (short) 8,
                        "equipped", (short) 3, (short) 8,
                        4124, 8220, 12316, 16412, 20508, 24576, 28672, 0, 0, true
                ),
                new NpcRecord(
                        17719481L, "Well",
                        14.0f, 0.0f, 14.0f, (short) 64,
                        230, "normal", 27, (short) 1, (short) 32, (short) 1,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 996, true
                ),
                new NpcRecord(
                        17735883L, "Chocobo",
                        16.0f, 0.0f, 16.0f, (short) 0,
                        230, "normal", 25, (short) 0, (short) 32, (short) 0,
                        "chocobo", (short) 0, (short) 34,
                        0, 0x2001, 0, 0, 0, 0, 0, 0, 0, true
                )
        ));

        ZoneSimulationEngine appearanceEngine = createEngine(
                props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation(), npcRepo
        );

        try (var chObs = TestEmbeddedChannelUtil.createHarness();
             var chPeer = TestEmbeddedChannelUtil.createHarness()) {
            appearanceEngine.start();
            appearanceEngine.enqueueMovement(chObs.ctx(), 921L, 9201L,
                    new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
            appearanceEngine.enqueueMovement(chPeer.ctx(), 922L, 9202L,
                    new PlayerMovementRequest(5f, 0f, 5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

            Map<Long, EntitySpawnRecord> spawnsById = new HashMap<>();
            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                chObs.drain();
                spawnsById.clear();
                spawnsById.putAll(collectSpawns(chObs));
                assertThat(spawnsById).containsKeys(17719297L, 17719298L, 17719481L, 17735883L, 9202L);
            });

            ActorAppearance ceraule = spawnsById.get(17719297L).appearance();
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

            ActorAppearance aubejart = spawnsById.get(17719298L).appearance();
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

            ActorAppearance well = spawnsById.get(17719481L).appearance();
            assertThat(well.lookType()).isEqualTo(ActorLookType.STANDARD);
            assertThat(well.modelId()).isEqualTo(996);
            assertThat(well.entityFlags()).isEqualTo(27);

            ActorAppearance chocobo = spawnsById.get(17735883L).appearance();
            assertThat(chocobo.lookType()).isEqualTo(ActorLookType.CHOCOBO);
            assertThat(chocobo.raceId()).isEqualTo(34);
            assertThat(chocobo.faceId()).isEqualTo(0);
            assertThat(chocobo.body()).isEqualTo(1);
            assertThat(chocobo.entityFlags()).isEqualTo(25);

            ActorAppearance peerPlayer = spawnsById.get(9202L).appearance();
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
        collisionProps.setZoneId(230);
        collisionProps.setCollisionEnabled(true);

        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == 230 ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f)) : Optional.empty()
        );
        svc.init();

        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                // Grounded NPC (moving = 8) above floor y = 2.0f should snap to y = 2.0f
                new NpcRecord(
                        17719326L, "Raminel",
                        -10.0f, 0.687f, 10.0f, (short) 154,
                        230, "normal", 4194331, (short) 4, (short) 32, (short) 8,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 2474, true
                ),
                // Airborne/fixed-height Moogle with bit 15 set (32783 = 0x800F, signed short = -32753) must NOT snap
                new NpcRecord(
                        17719437L, "Moogle",
                        0.0f, 0.0f, 1.5f, (short) 64,
                        230, "normal", 0, (short) 1, (short) 0, (short) 32783,
                        "standard", (short) 0, (short) 0,
                        0, 0, 0, 0, 0, 0, 0, 0, 82, true
                )
        ));
        charRepo.records.put(9301L, characterRecord(9301L, 1, "FloorObserver", 230, 0f, 2.0f, 0f));

        ZoneSimulationEngine snappedEngine = createEngine(
                collisionProps, new SpatialGrid(), charRepo, svc, new NpcPatrolSimulation(), npcRepo
        );
        try (var observer = TestEmbeddedChannelUtil.createHarness()) {
            snappedEngine.start();
            snappedEngine.enqueueMovement(observer.ctx(), 931L, 9301L,
                    new PlayerMovementRequest(0f, 2.0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                observer.drain();
                Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
                assertThat(spawns).containsKeys(17719326L, 17719437L);
                assertThat(spawns.get(17719326L).y()).isCloseTo(2.0f, within(0.001f));
                assertThat(spawns.get(17719437L).y()).isCloseTo(0.0f, within(0.001f));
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
        collisionProps.setZoneId(230);
        collisionProps.setCollisionEnabled(true);

        ZoneCollisionService emptyCollisionSvc = new ZoneCollisionService(collisionProps, zoneId -> Optional.empty());
        emptyCollisionSvc.init();

        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                new NpcRecord(
                        17719634L, "Atmacite Refiner",
                        -102.0f, 1.5f, -16.0f, (short) 64,
                        230, "normal", 0, (short) 0, (short) 0, (short) 8,
                        "equipped", (short) 4, (short) 7,
                        4116, 8217, 12300, 16386, 20482, 24576, 28672, 0, 0, true
                )
        ));
        charRepo.records.put(9401L, characterRecord(9401L, 1, "NoMapObserver", 230, -100.0f, 1.5f, -16.0f));

        ZoneSimulationEngine noMapEngine = createEngine(
                collisionProps, new SpatialGrid(), charRepo, emptyCollisionSvc, new NpcPatrolSimulation(), npcRepo
        );
        try (var observer = TestEmbeddedChannelUtil.createHarness()) {
            noMapEngine.start();
            noMapEngine.enqueueMovement(observer.ctx(), 941L, 9401L,
                    new PlayerMovementRequest(-100.0f, 1.5f, -16.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                observer.drain();
                Map<Long, EntitySpawnRecord> spawns = collectSpawns(observer);
                assertThat(spawns).containsKey(17719634L);
                assertThat(spawns.get(17719634L).y()).isCloseTo(1.5f, within(0.001f));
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
        patrolProps.setZoneId(230);
        patrolProps.setCollisionEnabled(false);
        patrolProps.setNpcPatrolsEnabled(false);

        NpcJdbcRepository npcRepo = npcRepoReturning(List.of(
                new NpcRecord(
                        17719340L, "Glenne",
                        -121.512833f, -2.0f, 14.492509f, (short) 64,
                        230, "normal", 0, (short) 0, (short) 0, (short) 8,
                        "equipped", (short) 2, (short) 4,
                        4096, 8200, 12296, 16392, 20488, 24576, 28672, 0, 0, true
                )
        ));
        charRepo.records.put(9501L, characterRecord(9501L, 1, "PatrolWatcher", 230, -121.5f, -2.0f, 14.5f));

        ZoneSimulationEngine patrolEngine = createEngine(
                patrolProps, new SpatialGrid(), charRepo, new ZoneCollisionService(patrolProps), new NpcPatrolSimulation(), npcRepo
        );
        try (var observer = TestEmbeddedChannelUtil.createHarness()) {
            patrolEngine.start();
            patrolEngine.enqueueMovement(observer.ctx(), 951L, 9501L,
                    new PlayerMovementRequest(-121.5f, -2.0f, 14.5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                observer.drain();
                assertThat(collectSpawns(observer)).containsKey(17719340L);
            });

            // Drive several more ticks via observer movement and verify Glenne emits zero patrol updates
            for (long clientTick = 2L; clientTick <= 6L; clientTick++) {
                final long expectedTick = clientTick;
                patrolEngine.enqueueMovement(observer.ctx(), 951L, 9501L,
                        new PlayerMovementRequest(-121.5f, -2.0f, 14.5f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, expectedTick));
                await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
                    observer.drain();
                    assertThat(collectMovementResponses(observer))
                            .anySatisfy(r -> assertThat(r.clientTick()).isEqualTo(expectedTick));
                });
            }

            assertThat(collectUpdatesFor(observer, 17719340L)).isEmpty();
        } finally {
            patrolEngine.stop();
        }
    }

    private ZoneSimulationEngine createEngine(
            ZoneServerProperties engineProps,
            SpatialGrid grid,
            CharacterRepository repo,
            ZoneCollisionService colService,
            NpcPatrolSimulation patrolSim,
            NpcJdbcRepository npcRepo) {
        return createEngine(engineProps, grid, repo, colService, patrolSim, npcRepo, dispatcher);
    }

    private ZoneSimulationEngine createEngine(
            ZoneServerProperties engineProps,
            SpatialGrid grid,
            CharacterRepository repo,
            ZoneCollisionService colService,
            NpcPatrolSimulation patrolSim,
            NpcJdbcRepository npcRepo,
            VirtualThreadTaskDispatcher taskDispatcher) {
        return new ZoneSimulationEngine(
                engineProps,
                grid,
                repo,
                zoneLineRepo,
                taskDispatcher,
                colService,
                patrolSim,
                npcRepo,
                null
        );
    }

    private int registerPlayerViaMovement(
            ZoneSimulationEngine targetEngine,
            TestEmbeddedChannelUtil.ChannelHarness harness,
            long sessionId,
            long charId,
            CharacterRecord rec) {
        targetEngine.enqueueMovement(
                harness.ctx(), sessionId, charId,
                new PlayerMovementRequest(rec.posX(), rec.posY(), rec.posZ(), 0f, 0f, 0f, rec.rotYaw(), rec.rotPitch(), MovementFlags.IDLE, 1L)
        );
        AtomicInteger ticks = new AtomicInteger(0);
        await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
            targetEngine.tick();
            ticks.incrementAndGet();
            assertThat(collectMovementResponses(harness))
                    .anySatisfy(r -> assertThat(r.characterId()).isEqualTo(charId));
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

    private static NpcJdbcRepository npcRepoReturning(List<NpcRecord> npcs) {
        return (NpcJdbcRepository) Proxy.newProxyInstance(
                NpcJdbcRepository.class.getClassLoader(),
                new Class<?>[]{NpcJdbcRepository.class},
                (proxy, method, args) -> "findByZoneId".equals(method.getName()) ? npcs : List.of()
        );
    }

    private static ZoneLineJdbcRepository zoneLineRepoReturning(List<ZoneLineRecord> lines) {
        return (ZoneLineJdbcRepository) Proxy.newProxyInstance(
                ZoneLineJdbcRepository.class.getClassLoader(),
                new Class<?>[]{ZoneLineJdbcRepository.class},
                (proxy, method, args) -> "findBySourceZoneId".equals(method.getName()) ? lines : List.of()
        );
    }

    private static CharacterRecord characterRecord(long charId, int worldId, String name, int zoneId, float x, float y, float z) {
        return new CharacterRecord(
                1L, charId, worldId, name, (short) 1, (short) 0, (short) 1,
                (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
                zoneId, x, y, z, 0.0f, 0.0f,
                zoneId, x, y, z, Instant.now()
        );
    }
}

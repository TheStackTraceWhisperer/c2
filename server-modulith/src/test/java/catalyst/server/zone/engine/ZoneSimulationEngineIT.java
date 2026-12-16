package catalyst.server.zone.engine;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.domain.character.MovementFlags;
import catalyst.protocol.ProtocolConstants;
import catalyst.server.config.ZoneServerProperties;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.entity.NpcRecord;
import catalyst.server.repository.CharacterRepository;
import catalyst.server.support.PostgresTestSupport;
import catalyst.server.support.TestEmbeddedChannelUtil;
import catalyst.server.zone.collision.ZoneCollisionService;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import catalyst.server.zone.patrol.NpcPatrolSimulation;
import catalyst.server.zone.spatial.SpatialGrid;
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
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class ZoneSimulationEngineIT extends ZoneSimulationEngineITBase {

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

        CharacterRecord persistedObserver = charRepo.findById(observerRec.characterId()).orElseThrow();
        assertThat(persistedObserver.posX()).isEqualTo(-90.5f);
        assertThat(charRepo.findById(17719297L)).isEmpty();
        assertThat(charRepo.findById(17719328L)).isEmpty();
        assertThat(charRepo.findById(17719370L)).isEmpty();
    }

    @Test
    @DisplayName("LSB Spawn Filter: authentic NPC loading broadcasts valid actors via AoI and skips doors, ships, status_4, blanks, zero-model standard, and cutscene_only")
    void testLoadAuthenticNpcsAppliesNpcSpawnFilter() {
        seedNpcFilterFixtures();

        CharacterRecord northRec = seedCharacter(defaultAccount.id(), 1, "ObsNorth", TEST_ZONE_ID, -25.0f, 0.0f, 0.0f);
        CharacterRecord southRec = seedCharacter(defaultAccount.id(), 1, "ObsSouth", TEST_ZONE_ID, 0.0f, 0.0f, -100.0f);
        ZoneSimulationEngine filteredEngine = createEngine(
                props, new SpatialGrid(), charRepo, collisionService, new NpcPatrolSimulation()
        );

        try (var obsNorth = TestEmbeddedChannelUtil.createHarness();
             var obsSouth = TestEmbeddedChannelUtil.createHarness()) {
            filteredEngine.start();
            filteredEngine.enqueueMovement(obsNorth.ctx(), 201L, northRec.characterId(),
                    new PlayerMovementRequest(-25.0f, 0.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
            filteredEngine.enqueueMovement(obsSouth.ctx(), 202L, southRec.characterId(),
                    new PlayerMovementRequest(0.0f, 0.0f, -100.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));

            await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
                obsNorth.drain();
                obsSouth.drain();
                Map<Long, EntitySpawnRecord> northSpawns = collectSpawns(obsNorth);
                assertThat(northSpawns).containsKeys(9010001L, 9010002L);
                assertThat(northSpawns).doesNotContainKeys(9010004L, 9010005L, 9010006L, 9010007L, 9010008L, 9010009L);
                assertThat(collectSpawns(obsSouth)).containsKey(9010003L);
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

            asyncEngine.enqueueMovement(h1.ctx(), 2001L, walkerId, new PlayerMovementRequest(10.5f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 1L));
            asyncEngine.enqueueMovement(h1.ctx(), 2001L, walkerId, new PlayerMovementRequest(11.0f, 0f, 10f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
            asyncEngine.enqueueMovement(h2.ctx(), 2002L, loadedRecord.characterId(), new PlayerMovementRequest(20.5f, 0f, 20f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));

            long startNs = System.nanoTime();
            asyncEngine.tick();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)).isLessThan(2000L);
            assertThat(dbRelease.getCount()).isEqualTo(1L);
            assertThat(h2.outbound()).anySatisfy(p -> assertThat(((PlayerMovementResponse) p).x()).isEqualTo(20.5f));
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

            engine.enqueueMovement(h2.ctx(), 502L, neighborRec.characterId(),
                    new PlayerMovementRequest(5.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));
            engine.tick();

            List<ZoneStateDeltaMessage> moveDeltas = h1.outbound().stream()
                    .filter(ZoneStateDeltaMessage.class::isInstance)
                    .map(ZoneStateDeltaMessage.class::cast)
                    .toList();
            assertThat(moveDeltas).hasSize(1);
            assertThat(moveDeltas.get(0).updates().get(0).characterId()).isEqualTo(neighborRec.characterId());
            assertThat(moveDeltas.get(0).updates().get(0).x()).isEqualTo(5.5f);

            h1.outbound().clear();
            for (int i = 0; i < 10; i++) {
                engine.tick();
            }
            assertThat(h1.outbound().stream().filter(ZoneStateDeltaMessage.class::isInstance)).isEmpty();
        }

        engine.stop();
        assertThat(charRepo.findById(neighborRec.characterId()).orElseThrow().posX()).isEqualTo(5.5f);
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
                engine.enqueueMovement(peerHarness.ctx(), 6000L + i, peer.characterId(),
                        new PlayerMovementRequest(px, 0f, pz, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
            }
            await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
                engine.tick();
                for (TestEmbeddedChannelUtil.ChannelHarness peerHarness : peerHarnesses) {
                    assertThat(collectMovementResponses(peerHarness)).isNotEmpty();
                }
            });

            registerPlayerViaMovement(engine, observerHarness, 600L, observerRec);
            assertAoIChunkedSpawnsAndUpdates(observerHarness, peerRecords, peerHarnesses);
        } finally {
            for (TestEmbeddedChannelUtil.ChannelHarness peerHarness : peerHarnesses) {
                peerHarness.close();
            }
        }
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
                    assertThat(charRepo.findById(disconnectRec.characterId()).orElseThrow().posX()).isEqualTo(2.0f));

            try (var floodHarness = TestEmbeddedChannelUtil.createHarness()) {
                registerPlayerViaMovement(engine, floodHarness, 912L, floodRec);
                PlayerMovementRequest req = new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 2L);
                for (int i = 0; i < ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE + 100; i++) {
                    engine.enqueueMovement(floodHarness.ctx(), 912L, floodRec.characterId(), req);
                }
                floodHarness.outbound().clear();
                engine.tick();
                assertThat(collectMovementResponses(floodHarness).size()).isEqualTo(ZoneSimulationEngine.MAX_MOVEMENT_QUEUE_SIZE);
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

            engine.tick();
            await().atMost(2, TimeUnit.SECONDS).untilAsserted(() ->
                    assertThat(charRepo.findById(heroRec.characterId()).orElseThrow().posX()).isEqualTo(2.0f)
            );
        }
    }

    @Test
    @DisplayName("AoI spawn appearance: emits stripped slots for Aubejart/Ceraule, modelId for standard NPCs, chocobo race resolution, and player race/face/size")
    void testAoISpawnEmitsAuthenticActorAppearances() {
        AccountRecord peerAccount = PostgresTestSupport.seedAccount("zone_sim_peer");
        CharacterRecord obsRec = seedCharacter(defaultAccount.id(), 1, "ObserverPlayer", TEST_ZONE_ID, 0f, 0f, 0f);
        CharacterRecord peerRec = charRepo.save(new CharacterRecord(
                peerAccount.id(), 0L, 1, "PeerElvaan", (short) 4, (short) 1, (short) 7,
                (short) 2, (short) 2, (short) 0, (short) 5, (short) 25, (short) 3, (short) 12,
                TEST_ZONE_ID, 5f, 0f, 5f, 0f, 0f, TEST_ZONE_ID, 5f, 0f, 5f, Instant.now()
        ));
        seedAppearanceFixtures();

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
            assertExpectedAppearances(spawnsById, peerRec.characterId());
        } finally {
            appearanceEngine.stop();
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
                    assertThat(collectMovementResponses(observer)).anySatisfy(r -> assertThat(r.clientTick()).isEqualTo(expectedTick));
                });
            }
            assertThat(collectUpdatesFor(observer, 17719328L)).isEmpty();
        } finally {
            patrolEngine.stop();
        }
    }

    private void assertAoIChunkedSpawnsAndUpdates(
            TestEmbeddedChannelUtil.ChannelHarness observerHarness,
            List<CharacterRecord> peerRecords,
            List<TestEmbeddedChannelUtil.ChannelHarness> peerHarnesses
    ) {
        List<ZoneStateDeltaMessage> spawnDeltas = observerHarness.outbound().stream()
                .filter(ZoneStateDeltaMessage.class::isInstance).map(ZoneStateDeltaMessage.class::cast).toList();
        assertThat(spawnDeltas.size()).isGreaterThanOrEqualTo(9);
        Set<Long> spawnedIds = new HashSet<>();
        for (ZoneStateDeltaMessage delta : spawnDeltas) {
            assertThat(delta.spawns().size()).isLessThanOrEqualTo(ZoneSimulationEngine.MAX_SPAWNS_PER_DELTA);
            assertThat(ForySerializationProvider.get().serialize(delta).length).isLessThan(ProtocolConstants.MAX_PAYLOAD_SIZE);
            delta.spawns().forEach(s -> spawnedIds.add(s.characterId()));
        }
        assertThat(spawnedIds).hasSize(260);

        observerHarness.outbound().clear();
        for (int i = 0; i < 260; i++) {
            float px = ((i + 1) % 20) * 0.5f + 0.5f;
            float pz = ((i + 1) / 20) * 0.5f;
            engine.enqueueMovement(peerHarnesses.get(i).ctx(), 6001L + i, peerRecords.get(i).characterId(),
                    new PlayerMovementRequest(px, 0f, pz, 1.0f, 0f, 0f, 90f, 0f, MovementFlags.FORWARD, 2L));
        }
        engine.tick();

        List<ZoneStateDeltaMessage> updateDeltas = observerHarness.outbound().stream()
                .filter(ZoneStateDeltaMessage.class::isInstance).map(ZoneStateDeltaMessage.class::cast).toList();
        assertThat(updateDeltas.size()).isGreaterThanOrEqualTo(5);
        int totalUpdates = 0;
        for (ZoneStateDeltaMessage delta : updateDeltas) {
            assertThat(delta.updates().size()).isLessThanOrEqualTo(ZoneSimulationEngine.MAX_UPDATES_PER_DELTA);
            assertThat(ForySerializationProvider.get().serialize(delta).length).isLessThan(ProtocolConstants.MAX_PAYLOAD_SIZE);
            totalUpdates += delta.updates().size();
        }
        assertThat(totalUpdates).isEqualTo(260);
    }

    private void seedNpcFilterFixtures() {
        PostgresTestSupport.saveNpc(new NpcRecord(9010001L, "Ceraule", -86.077f, 1.999f, -34.793f, (short) 115, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 14, "equipped", (short) 3, (short) 2, 4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true));
        PostgresTestSupport.saveNpc(new NpcRecord(9010002L, "Well", -25.189f, -2.000f, 39.299f, (short) 64, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1, "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 996, true));
        PostgresTestSupport.saveNpc(new NpcRecord(9010003L, "Chocobo", 9.956f, -3.000f, -110.892f, (short) 0, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1, "chocobo", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010004L, "_6r0", 12.0f, 0.0f, 15.0f, (short) 0, TEST_ZONE_ID, "normal", 4099, (short) 0, (short) 0, 0, "door", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010005L, "Ship_Trigger", 0.0f, 0.0f, 0.0f, (short) 0, TEST_ZONE_ID, "normal", 0, (short) 0, (short) 0, 0, "ship", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010006L, "HiddenEventNpc", 5.0f, 0.0f, 5.0f, (short) 0, TEST_ZONE_ID, "status_4", 27, (short) 0, (short) 32, 0, "equipped", (short) 1, (short) 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010007L, "blank", 0.0f, 0.0f, 0.0f, (short) 0, TEST_ZONE_ID, "normal", 2327, (short) 0, (short) 32, 0, "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 963, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010008L, "CutsceneActor", 1.0f, 0.0f, 1.0f, (short) 0, TEST_ZONE_ID, "cutscene_only", 27, (short) 0, (short) 32, 0, "equipped", (short) 1, (short) 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
        PostgresTestSupport.saveNpc(new NpcRecord(9010009L, "UnmodeledTrigger", 2.0f, 0.0f, 2.0f, (short) 0, TEST_ZONE_ID, "normal", 27, (short) 0, (short) 32, 0, "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false));
    }

    private void seedAppearanceFixtures() {
        PostgresTestSupport.saveNpc(new NpcRecord(9011001L, "Ceraule", 10.0f, 0.0f, 10.0f, (short) 115, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 14, "equipped", (short) 3, (short) 2, 4108, 8204, 12300, 16396, 20492, 24576, 28672, 0, 0, true));
        PostgresTestSupport.saveNpc(new NpcRecord(9011002L, "Aubejart", 12.0f, 0.0f, 12.0f, (short) 64, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 8, "equipped", (short) 3, (short) 8, 4124, 8220, 12316, 16412, 20508, 24576, 28672, 0, 0, true));
        PostgresTestSupport.saveNpc(new NpcRecord(9011003L, "Well", 14.0f, 0.0f, 14.0f, (short) 64, TEST_ZONE_ID, "normal", 27, (short) 1, (short) 32, 1, "standard", (short) 0, (short) 0, 0, 0, 0, 0, 0, 0, 0, 0, 996, true));
        PostgresTestSupport.saveNpc(new NpcRecord(9011004L, "Chocobo", 16.0f, 0.0f, 16.0f, (short) 0, TEST_ZONE_ID, "normal", 25, (short) 0, (short) 32, 0, "chocobo", (short) 0, (short) 34, 0, 0x2001, 0, 0, 0, 0, 0, 0, 0, true));
    }

    private static void assertExpectedAppearances(Map<Long, EntitySpawnRecord> spawnsById, long peerCharId) {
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

        assertThat(spawnsById.get(peerCharId).appearance()).isEqualTo(ActorAppearance.forPlayer(4, 7, 2));
    }
}

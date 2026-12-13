package com.example.zone.engine;

import com.example.asset.collision.CollisionMap;
import com.example.asset.collision.CollisionMesh;
import com.example.asset.collision.CollisionObject;
import com.example.asset.collision.CollisionObjectGroup;
import com.example.asset.collision.CollisionTransform;
import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.Matrix4f;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;
import com.example.common.protocol.MovementFlags;
import com.example.config.ZoneServerProperties;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.NpcRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.protocol.ZoneTransferRequestControlMessage;
import com.example.support.PostgresTestSupport;
import com.example.support.SyntheticCollisionFixtures;
import com.example.support.TestEmbeddedChannelUtil;
import com.example.zone.collision.ZoneCollisionService;
import com.example.zone.dto.EntitySpawnRecord;
import com.example.zone.dto.PlayerMovementRequest;
import com.example.zone.dto.PlayerMovementResponse;
import com.example.zone.patrol.NpcPatrolSimulation;
import com.example.zone.spatial.SpatialGrid;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class ZoneSimulationEnginePhysicsIT extends ZoneSimulationEngineITBase {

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
            assertThat(authX).isCloseTo(10.5f, within(0.01f));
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
            assertThat(clampedResp.x()).isCloseTo(authX, within(0.01f));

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
        ZoneServerProperties collisionProps = collisionProps(TEST_ZONE_ID);
        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == TEST_ZONE_ID
                        ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f))
                        : Optional.empty()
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
        ZoneServerProperties collisionProps = collisionProps(TEST_ZONE_ID);
        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == TEST_ZONE_ID
                        ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f))
                        : Optional.empty()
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
    @DisplayName("Grounded NPCs snap to CollisionMap floor on spawn while moving & 0x8000 NPCs keep raw DB height")
    void testGroundedNpcSnapsToFloorAndFloatingBit15Preserved() {
        ZoneServerProperties collisionProps = collisionProps(TEST_ZONE_ID);
        ZoneCollisionService svc = new ZoneCollisionService(
                collisionProps,
                zoneId -> zoneId == TEST_ZONE_ID
                        ? Optional.of(SyntheticCollisionFixtures.flatFloorMap(50.0f, 2.0f))
                        : Optional.empty()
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
        ZoneServerProperties collisionProps = collisionProps(TEST_ZONE_ID);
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
    @DisplayName("Zone-line OBB entry emits ZoneTransferRequestControlMessage without clobbering DB, abort pushes player back with cooldown, and zoneTransfer disconnect skips stale DB flush")
    void testZoneLineTransferRequestAbortCooldownAndTransferDisconnectNoFlush() {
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

        float outsideX = gate.centerX();
        float outsideY = gate.centerY();
        float outsideZ = gate.centerZ() - gate.extentZ() - 1.0f;
        CharacterRecord traveler = seedCharacter(defaultAccount.id(), 1, "ZoneTraveler", 230, outsideX, outsideY, outsideZ);

        ZoneSimulationEngine z230Engine = createEngine(
                z230Props, new SpatialGrid(), charRepo, new ZoneCollisionService(z230Props), new NpcPatrolSimulation()
        );
        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            z230Engine.start();
            registerPlayerViaMovement(z230Engine, harness, 960L, traveler);
            harness.outbound().clear();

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

            assertZoneLineAbortCooldownAndDisconnect(z230Engine, harness, traveler, gate, outsideZ);
        } finally {
            z230Engine.stop();
        }
        assertThat(charRepo.findById(traveler.characterId()).orElseThrow().zoneId()).isEqualTo(231);
    }

    @Test
    @DisplayName("Physics integration: high spawns ground onto collision floor via findGroundedFloorY and 40m free-falls never rubberband")
    void testHighSpawnGroundingAndNonRubberbandedLargeDrop() {
        ZoneServerProperties colProps = collisionProps(TEST_ZONE_ID);
        CollisionMap ledgeFloor = buildLedgeAndFloorMap();
        ZoneCollisionService colSvc = new ZoneCollisionService(
                colProps, zoneId -> zoneId == TEST_ZONE_ID ? Optional.of(ledgeFloor) : Optional.empty()
        );
        colSvc.init();

        CharacterRecord highSpawner = seedCharacter(defaultAccount.id(), 1, "HighSpawner", TEST_ZONE_ID, 10.0f, -10.0f, 0.0f);
        CharacterRecord cliffDiver = seedCharacter(defaultAccount.id(), 1, "CliffDiver", TEST_ZONE_ID, -1.0f, -30.0f, 0.0f);

        ZoneSimulationEngine physicsEngine = createEngine(
                colProps, new SpatialGrid(), charRepo, colSvc, new NpcPatrolSimulation()
        );
        try (var spawnHarness = TestEmbeddedChannelUtil.createHarness();
             var dropHarness = TestEmbeddedChannelUtil.createHarness()) {
            physicsEngine.enqueueMovement(spawnHarness.ctx(), 970L, highSpawner.characterId(),
                    new PlayerMovementRequest(10.0f, 10.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.IDLE, 1L));
            await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
                physicsEngine.tick();
                List<PlayerMovementResponse> resps = collectMovementResponses(spawnHarness);
                assertThat(resps).isNotEmpty();
                assertThat(resps.get(0).y()).isCloseTo(10.0f, within(0.01f));
                assertThat(resps.get(0).reconciled()).isFalse();
            });

            registerPlayerViaMovement(physicsEngine, dropHarness, 971L, cliffDiver);
            simulateDropAndAssertMonotonic(physicsEngine, dropHarness, cliffDiver);
        } finally {
            physicsEngine.stop();
        }
    }

    @Test
    @DisplayName("Steady forward movement echoes exact client coordinates without artificial lead offset")
    void testSteadyForwardMovementEchoesExactClientPositionWithoutLeadOffset() {
        CharacterRecord runnerRec = seedCharacter(defaultAccount.id(), 1, "SteadyRunner", TEST_ZONE_ID, 0.0f, 0.0f, 0.0f);

        try (var harness = TestEmbeddedChannelUtil.createHarness()) {
            registerPlayerViaMovement(engine, harness, 702L, runnerRec);
            harness.outbound().clear();

            float z = 0.0f;
            for (long clientTick = 2L; clientTick <= 11L; clientTick++) {
                z += 0.30f; // 6.0 m/s * 0.05s per 20Hz server tick
                engine.enqueueMovement(harness.ctx(), 702L, runnerRec.characterId(), new PlayerMovementRequest(
                        0.0f, 0.0f, z, 0.0f, 0.0f, 6.0f, 0.0f, 0.0f, MovementFlags.FORWARD, clientTick));
                engine.tick();

                List<PlayerMovementResponse> resps = collectMovementResponses(harness);
                assertThat(resps).hasSize(1);
                PlayerMovementResponse resp = resps.get(0);
                assertThat(resp.reconciled()).isFalse();
                assertThat(resp.clientTick()).isEqualTo(clientTick);
                assertThat(resp.x()).isCloseTo(0.0f, within(1e-4f));
                assertThat(resp.y()).isCloseTo(0.0f, within(1e-4f));
                assertThat(resp.z()).isCloseTo(z, within(1e-4f));
                harness.outbound().clear();
            }
        }
    }

    private void assertZoneLineAbortCooldownAndDisconnect(
            ZoneSimulationEngine z230Engine,
            TestEmbeddedChannelUtil.ChannelHarness harness,
            CharacterRecord traveler,
            ZoneLineRecord gate,
            float outsideZ
    ) {
        harness.outbound().clear();
        z230Engine.abortZoneTransfer(960L, traveler.characterId(), 231, "Target zone unavailable");
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
            harness.drain();
            assertThat(collectMovementResponses(harness)).anySatisfy(r -> {
                assertThat(r.reconciled()).isTrue();
                assertThat(r.z()).isCloseTo(outsideZ, within(0.05f));
            });
        });

        harness.outbound().clear();
        z230Engine.enqueueMovement(harness.ctx(), 960L, traveler.characterId(),
                new PlayerMovementRequest(gate.centerX(), gate.centerY(), gate.centerZ(), 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 3L));
        await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
            harness.drain();
            assertThat(collectMovementResponses(harness)).anySatisfy(r -> assertThat(r.clientTick()).isEqualTo(3L));
        });
        assertThat(harness.outbound().stream().filter(ZoneTransferRequestControlMessage.class::isInstance)).isEmpty();

        charRepo.updatePosition(traveler.characterId(), 231, gate.destX(), gate.destY(), gate.destZ(), gate.destYaw(), 0f);
        z230Engine.removeEntityBySession(960L, true);
        await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
            CharacterRecord persisted = charRepo.findById(traveler.characterId()).orElseThrow();
            assertThat(persisted.zoneId()).isEqualTo(231);
            assertThat(persisted.posZ()).isCloseTo(gate.destZ(), within(0.01f));
        });
    }

    private void simulateDropAndAssertMonotonic(
            ZoneSimulationEngine physicsEngine,
            TestEmbeddedChannelUtil.ChannelHarness dropHarness,
            CharacterRecord cliffDiver
    ) {
        dropHarness.outbound().clear();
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
            // Keep mid-air sendY strictly above floor y=+10.0f until final landing tick
            float sendY = landed ? 10.0f : Math.min(9.9f, nextY);
            physicsEngine.enqueueMovement(dropHarness.ctx(), 971L, cliffDiver.characterId(),
                    new PlayerMovementRequest(curX, sendY, 0.0f, 0f, sendVy, 0f, 0f, 0f, flags, clientTick++));
            physicsEngine.tick();
            curY = nextY;
        }

        List<PlayerMovementResponse> dropResponses = collectMovementResponses(dropHarness);
        assertThat(dropResponses.size()).isGreaterThan(30);
        float prevY = -30.0f;
        int midAirAcceptedTicks = 0;
        for (int i = 0; i < dropResponses.size(); i++) {
            PlayerMovementResponse r = dropResponses.get(i);
            assertThat(r.y()).isGreaterThanOrEqualTo(prevY - 1e-4f);
            if (r.y() < 9.95f) {
                assertThat(r.reconciled()).isFalse();
                midAirAcceptedTicks++;
            }
            prevY = r.y();
        }
        assertThat(midAirAcceptedTicks).isGreaterThan(30);
        assertThat(dropResponses.get(dropResponses.size() - 1).y()).isCloseTo(10.0f, within(0.01f));
    }

    private static ZoneServerProperties collisionProps(int zoneId) {
        ZoneServerProperties props = new ZoneServerProperties();
        props.setHost("127.0.0.1");
        props.setPort(9000);
        props.setZoneId(zoneId);
        props.setCollisionEnabled(true);
        return props;
    }

    private static CollisionMap buildLedgeAndFloorMap() {
        Vector3f up = new Vector3f(0f, -1f, 0f);
        TriFlags flags0 = new TriFlags(0);
        List<CollisionTriangle> tris = List.of(
                new CollisionTriangle(new Vector3f(-45f, 10f, -45f), new Vector3f(45f, 10f, -45f), new Vector3f(45f, 10f, 45f), up, flags0, TerrainType.STONE),
                new CollisionTriangle(new Vector3f(-45f, 10f, -45f), new Vector3f(45f, 10f, 45f), new Vector3f(-45f, 10f, 45f), up, flags0, TerrainType.STONE),
                new CollisionTriangle(new Vector3f(-45f, -30f, -45f), new Vector3f(0f, -30f, -45f), new Vector3f(0f, -30f, 45f), up, flags0, TerrainType.STONE),
                new CollisionTriangle(new Vector3f(-45f, -30f, -45f), new Vector3f(0f, -30f, 45f), new Vector3f(-45f, -30f, 45f), up, flags0, TerrainType.STONE)
        );
        BoundingBox bbox = new BoundingBox(new Vector3f(-45f, -30f, -45f), new Vector3f(45f, 10f, 45f));
        CollisionMesh mesh = new CollisionMesh(1, tris, bbox);
        Matrix4f idMat = new Matrix4f();
        CollisionObject obj = new CollisionObject(1, mesh, new CollisionTransform(1, idMat, idMat, 0, 0, null, 0, ""));
        return new CollisionMap(1, 1, 100, 100, 1, 1, new CollisionObjectGroup[][]{{new CollisionObjectGroup(1, List.of(obj))}});
    }
}

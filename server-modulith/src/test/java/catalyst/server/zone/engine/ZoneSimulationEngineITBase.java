package catalyst.server.zone.engine;

import catalyst.domain.character.MovementFlags;
import catalyst.server.config.ZoneServerProperties;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.repository.CharacterJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import catalyst.server.repository.NpcJdbcRepository;
import catalyst.server.repository.ZoneLineJdbcRepository;
import catalyst.server.support.PostgresTestSupport;
import catalyst.server.support.TestEmbeddedChannelUtil;
import catalyst.server.zone.collision.ZoneCollisionService;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import catalyst.server.zone.patrol.NpcPatrolSimulation;
import catalyst.server.zone.spatial.SpatialGrid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

abstract class ZoneSimulationEngineITBase {

    protected static final int TEST_ZONE_ID = 901;

    protected ZoneServerProperties props;
    protected SpatialGrid spatialGrid;
    protected CharacterJdbcRepository charJdbcRepo;
    protected CharacterRepository charRepo;
    protected NpcJdbcRepository npcRepo;
    protected ZoneLineJdbcRepository zoneLineRepo;
    protected VirtualThreadTaskDispatcher dispatcher;
    protected ZoneCollisionService collisionService;
    protected ZoneSimulationEngine engine;
    protected AccountRecord defaultAccount;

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

    protected ZoneSimulationEngine createEngine(
            ZoneServerProperties engineProps,
            SpatialGrid grid,
            CharacterRepository repo,
            ZoneCollisionService colService,
            NpcPatrolSimulation patrolSim
    ) {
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

    protected CharacterRecord seedCharacter(
            long accountId, int worldId, String name, int zoneId, float x, float y, float z
    ) {
        return charRepo.save(new CharacterRecord(
                accountId, 0L, worldId, name, (short) 1, (short) 0, (short) 1,
                (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 0, (short) 0,
                zoneId, x, y, z, 0.0f, 0.0f,
                zoneId, x, y, z, Instant.now()
        ));
    }

    protected int registerPlayerViaMovement(
            ZoneSimulationEngine targetEngine,
            TestEmbeddedChannelUtil.ChannelHarness harness,
            long sessionId,
            CharacterRecord rec
    ) {
        targetEngine.enqueueMovement(
                harness.ctx(), sessionId, rec.characterId(),
                new PlayerMovementRequest(
                        rec.posX(), rec.posY(), rec.posZ(),
                        0f, 0f, 0f, rec.rotYaw(), rec.rotPitch(), MovementFlags.IDLE, 1L
                )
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

    protected static List<PlayerMovementResponse> collectMovementResponses(TestEmbeddedChannelUtil.ChannelHarness harness) {
        return harness.outbound().stream()
                .filter(PlayerMovementResponse.class::isInstance)
                .map(PlayerMovementResponse.class::cast)
                .toList();
    }

    protected static Map<Long, EntitySpawnRecord> collectSpawns(TestEmbeddedChannelUtil.ChannelHarness harness) {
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

    protected static List<EntityMovementUpdate> collectUpdatesFor(
            TestEmbeddedChannelUtil.ChannelHarness harness,
            long characterId
    ) {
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

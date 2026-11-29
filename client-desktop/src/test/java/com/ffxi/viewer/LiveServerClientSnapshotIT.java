// package com.ffxi.viewer;
//
// import com.example.asset.config.FfxiPathConfig;
// import com.example.client.desktop.capture.ScreenshotCapture;
// import com.example.client.desktop.engine.services.state.ApplicationStateService;
// import com.example.client.desktop.engine.services.window.WindowService;
// import com.example.client.desktop.input.MovementInputHandler;
// import com.example.client.desktop.net.DesktopKeepAliveService;
// import com.example.client.desktop.net.DesktopNetworkAdapter;
// import com.example.client.desktop.scene.CameraMode;
// import com.example.client.desktop.scene.SceneCamera;
// import com.example.client.desktop.scene.WorldScene;
// import com.example.client.desktop.state.AuthenticatedState;
// import com.example.client.desktop.state.CharacterSelectedState;
// import com.example.client.desktop.state.InGameState;
// import com.example.client.desktop.state.RemoteActorSynchronizer;
// import com.example.client.desktop.state.UnauthenticatedState;
// import com.example.client.desktop.ui.DebugLogPanel;
// import com.example.client.desktop.ui.InGamePanel;
// import com.example.client.desktop.ui.map.InGameMapPanel;
// import com.example.client.desktop.ui.radar.RadarViewportConfig;
// import com.example.client.desktop.ui.radar.WorldRadarPanel;
// import com.example.client.state.ClientConnectionState;
// import com.example.client.state.ClientState;
// import com.example.common.protocol.JobId;
// import com.example.common.protocol.MovementFlags;
// import com.example.common.protocol.NationId;
// import com.example.common.protocol.RaceId;
// import com.example.common.time.VanadielTime;
// import com.example.config.ZoneServerProperties;
// import com.example.lobby.dto.CharacterSummary;
// import com.example.server.concurrent.VirtualThreadTaskDispatcher;
// import com.example.server.entity.AccountRecord;
// import com.example.server.entity.CharacterRecord;
// import com.example.server.entity.NpcRecord;
// import com.example.server.repository.AccountRepository;
// import com.example.server.repository.CharacterRepository;
// import com.example.server.repository.NpcJdbcRepository;
// import com.example.server.repository.ZoneLineJdbcRepository;
// import com.example.world.dto.ZoneTransferNotification;
// import com.example.zone.collision.ZoneCollisionService;
// import com.example.zone.dto.ActorAppearance;
// import com.example.zone.dto.ActorLookType;
// import com.example.zone.dto.PlayerMovementRequest;
// import com.example.zone.dto.PlayerMovementResponse;
// import com.example.zone.dto.ZoneStateDeltaMessage;
// import com.example.zone.engine.NpcSpawnFilter;
// import com.example.zone.engine.ZoneSimulationEngine;
// import com.example.zone.patrol.NpcPatrolSimulation;
// import com.example.zone.spatial.SpatialGrid;
// import com.ffxi.viewer.environment.WeatherPreset;
// import com.ffxi.viewer.model.LoadedZone;
// import io.micronaut.context.ApplicationContext;
// import io.micronaut.context.BeanProvider;
// import io.netty.channel.ChannelHandlerContext;
// import io.netty.channel.ChannelInboundHandlerAdapter;
// import io.netty.channel.ChannelOutboundHandlerAdapter;
// import io.netty.channel.ChannelPromise;
// import io.netty.channel.embedded.EmbeddedChannel;
// import org.junit.jupiter.api.AfterAll;
// import org.junit.jupiter.api.BeforeAll;
// import org.junit.jupiter.api.DisplayName;
// import org.junit.jupiter.api.Test;
// import org.mockito.Mockito;
// import org.testcontainers.containers.PostgreSQLContainer;
// import org.testcontainers.junit.jupiter.Container;
// import org.testcontainers.junit.jupiter.Testcontainers;
//
// import java.awt.image.BufferedImage;
// import java.nio.file.Files;
// import java.nio.file.Path;
// import java.time.Instant;
// import java.util.HashMap;
// import java.util.List;
// import java.util.Map;
// import java.util.Set;
// import java.util.concurrent.CopyOnWriteArrayList;
// import java.util.concurrent.TimeUnit;
//
// import static org.assertj.core.api.Assertions.assertThat;
// import static org.assertj.core.api.Assertions.within;
// import static org.awaitility.Awaitility.await;
// import static org.junit.jupiter.api.Assertions.assertNotNull;
// import static org.junit.jupiter.api.Assertions.assertTrue;
// import static org.junit.jupiter.api.Assumptions.assumeTrue;
//
// /**
//  * Live Server-Client E2E Integration Snapshot Suite.
//  * Boots a real PostgreSQL + Flyway database container via Testcontainers, wires real JDBC repositories into
//  * authoritative 20 Hz {@link ZoneSimulationEngine}s, drives locomotion via {@link MovementInputHandler},
//  * {@link SceneCamera} ({@link CameraMode#THIRD_PERSON}), and {@link InGameState}, and captures live
//  * OpenGL 4.6 Core screenshots validated via {@link SnapshotAssertions}.
//  */
// @Testcontainers(disabledWithoutDocker = true)
// public class LiveServerClientSnapshotIT {
//
//     @Container
//     static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
//             .withDatabaseName("mmo_platform")
//             .withUsername("postgres")
//             .withPassword("postgres");
//
//     private record WalkthroughStep(
//             String id,
//             String title,
//             float worldX,
//             float worldZ,
//             float playerYaw,
//             int movementFlags,
//             float horizontalSpeed,
//             float updateDt,
//             float camYaw,
//             float camPitch,
//             float camDist,
//             float fovDegrees
//     ) {
//         WalkthroughStep(
//                 String id, String title,
//                 float worldX, float worldZ, float playerYaw,
//                 int movementFlags, float horizontalSpeed, float updateDt,
//                 float camYaw, float camPitch, float camDist
//         ) {
//             this(id, title, worldX, worldZ, playerYaw, movementFlags, horizontalSpeed, updateDt, camYaw, camPitch, camDist, 48.0f);
//         }
//     }
//
//     private record ManagedZoneEngine(
//             ZoneSimulationEngine engine,
//             VirtualThreadTaskDispatcher dispatcher
//     ) implements AutoCloseable {
//         @Override
//         public void close() {
//             engine.stop();
//             dispatcher.shutdown();
//         }
//     }
//
//     private static final Path FFXI_ROOT = FfxiPathConfig.resolveFfxiInstallDirectory();
//     private static final int WIDTH = 1920;
//     private static final int HEIGHT = 1080;
//     private static final String PLAYER_NAME = "Adventurer";
//
//     private static ApplicationContext dbContext;
//     private static AccountRepository accountRepo;
//     private static CharacterRepository charRepo;
//     private static NpcJdbcRepository npcRepo;
//     private static ZoneLineJdbcRepository zoneLineRepo;
//     private static long testAccountId;
//
//     private static HeadlessGlContext glContext;
//     private static ClientState sharedClientState;
//     private static MovementInputHandler sharedMovementHandler;
//     private static SceneCamera sharedCamera;
//     private static InGameState sharedInGameState;
//
//     private static ManagedZoneEngine managedEngine230;
//
//     private record ClientSessionHarness(
//             ClientState clientState,
//             MovementInputHandler movementHandler,
//             EmbeddedChannel channel,
//             List<Object> outboundPackets,
//             ChannelHandlerContext ctx
//     ) implements AutoCloseable {
//         static ClientSessionHarness create(ClientState state, MovementInputHandler movementHandler) {
//             List<Object> packets = new CopyOnWriteArrayList<>();
//             EmbeddedChannel ch = new EmbeddedChannel(
//                     new ChannelOutboundHandlerAdapter() {
//                         @Override
//                         public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
//                             packets.add(msg);
//                             super.write(ctx, msg, promise);
//                         }
//                     },
//                     new ChannelInboundHandlerAdapter()
//             );
//             return new ClientSessionHarness(state, movementHandler, ch, packets, ch.pipeline().lastContext());
//         }
//
//         void drainPackets() {
//             channel.runPendingTasks();
//             while (!outboundPackets.isEmpty()) {
//                 Object packet = outboundPackets.remove(0);
//                 if (packet instanceof ZoneStateDeltaMessage delta) {
//                     clientState.applyZoneStateDelta(delta);
//                 } else if (packet instanceof PlayerMovementResponse resp) {
//                     movementHandler.reconcile(resp.x(), resp.y(), resp.z(), resp.reconciled());
//                     clientState.setLastServerTick(resp.serverTick());
//                 }
//             }
//         }
//
//         @Override
//         public void close() {
//             channel.finishAndReleaseAll();
//         }
//     }
//
//     @BeforeAll
//     @SuppressWarnings("unchecked")
//     static void initE2EEnvironment() {
//         assumeTrue(HeadlessGlContext.isDisplayAvailable(),
//                 "DISPLAY required for OpenGL 4.6 Core E2E snapshots (run via xvfb-run)");
//         assumeTrue(Files.isDirectory(FFXI_ROOT),
//                 "FFXI retail installation directory required at: " + FFXI_ROOT);
//
//         dbContext = ApplicationContext.run(Map.of(
//                 "datasources.default.url", POSTGRES.getJdbcUrl(),
//                 "datasources.default.username", POSTGRES.getUsername(),
//                 "datasources.default.password", POSTGRES.getPassword(),
//                 "datasources.default.driver-class-name", "org.postgresql.Driver",
//                 "flyway.datasources.default.enabled", "true"
//         ));
//         accountRepo = dbContext.getBean(AccountRepository.class);
//         charRepo = dbContext.getBean(CharacterRepository.class);
//         npcRepo = dbContext.getBean(NpcJdbcRepository.class);
//         zoneLineRepo = dbContext.getBean(ZoneLineJdbcRepository.class);
//
//         Instant now = Instant.now();
//         AccountRecord account = accountRepo.save(new AccountRecord(
//                 null, "e2e_adventurer", "e2e@test.internal", "$argon2id$dummy", "ACTIVE", now, now
//         ));
//         testAccountId = account.id();
//
//         long spawnable230 = npcRepo.findByZoneId(230).stream().filter(NpcSpawnFilter::shouldSpawn).count();
//         assertThat(spawnable230).as("Zone 230 Flyway filtered spawnable NPC count").isEqualTo(166L);
//
//         glContext = HeadlessGlContext.create();
//         sharedClientState = new ClientState();
//         sharedClientState.setConnectionState(ClientConnectionState.IN_ZONE);
//         sharedClientState.setCurrentWorldId(1);
//         sharedClientState.setCurrentZoneId(230);
//         sharedClientState.updateCharacters(List.of(
//                 new CharacterSummary(1L, PLAYER_NAME, 1, RaceId.HUME_MALE, (short) 2, 230, 75, NationId.SAN_D_ORIA, JobId.WARRIOR, JobId.MONK)
//         ));
//         sharedClientState.setSelectedCharacterId(1L);
//
//         sharedMovementHandler = new MovementInputHandler();
//         sharedCamera = new SceneCamera();
//         sharedCamera.setMode(CameraMode.THIRD_PERSON);
//
//         DesktopNetworkAdapter networkAdapter = Mockito.mock(DesktopNetworkAdapter.class);
//         WindowService windowService = Mockito.mock(WindowService.class);
//         Mockito.when(windowService.getHandle()).thenReturn(0L);
//
//         sharedInGameState = new InGameState(
//                 new InGamePanel(),
//                 new WorldRadarPanel(new RadarViewportConfig(), sharedClientState, sharedCamera),
//                 new DebugLogPanel(),
//                 new DesktopKeepAliveService(networkAdapter),
//                 sharedClientState,
//                 networkAdapter,
//                 Mockito.mock(ApplicationStateService.class),
//                 windowService,
//                 sharedMovementHandler,
//                 sharedCamera,
//                 Mockito.mock(BeanProvider.class),
//                 Mockito.mock(BeanProvider.class),
//                 Mockito.mock(BeanProvider.class),
//                 new InGameMapPanel()
//         );
//         sharedInGameState.init(testAccountId, 1L, PLAYER_NAME, 230, 5000L);
//         sharedInGameState.initOffscreenRenderers();
//
//         WorldScene scene = sharedInGameState.getWorldScene();
//         assertTrue(scene.isInitialized(), "WorldScene must initialize in OpenGL 4.6 Core context");
//         assertNotNull(scene.getFontMojiGlRenderer(), "FontMojiGlRenderer must initialize from retail ROM/0/1.DAT");
//         assertNotNull(scene.getLoadedZone(), "Zone 230 must be loaded in WorldScene");
//         scene.setWeatherPreset(WeatherPreset.FINE);
//         sharedInGameState.getHudOverlay().setManualTimeOverride(true);
//         sharedInGameState.getHudOverlay().setManualTimeHour(12.0f);
//
//         managedEngine230 = createAndStartZoneEngine(230, 9000);
//     }
//
//     @AfterAll
//     static void tearDownE2E() {
//         if (managedEngine230 != null) {
//             managedEngine230.close();
//         }
//         if (sharedInGameState != null) {
//             sharedInGameState.onExit();
//         }
//         if (glContext != null) {
//             glContext.close();
//         }
//         if (dbContext != null) {
//             dbContext.close();
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Integration Scenario 1: Spawn at Northern San d'Oria Archway, receive server delta, render live scene")
//     void testE2ESpawnAndRender() throws Exception {
//         long charId = insertCharacter("AdvSpawn", 230, 0.0f, -1.999f, 41.0f, 0.0f);
//         long sessionId = 99001L;
//         prepareClientForZone(230, 0.0f, -1.999f, 41.0f);
//
//         try (var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             managedEngine230.engine().registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).containsKeys(17719298L, 17719299L);
//             });
//
//             var aubejart = sharedClientState.getRemoteEntities().get(17719298L);
//             var ephauge = sharedClientState.getRemoteEntities().get(17719299L);
//
//             assertThat(aubejart.name()).isEqualTo("Aubejart");
//             assertThat(aubejart.appearance().lookType()).isEqualTo(ActorLookType.EQUIPPED);
//             assertThat(aubejart.appearance().raceId()).isEqualTo(3);
//             assertThat(aubejart.appearance().faceId()).isEqualTo(8);
//             assertThat(aubejart.appearance().head()).isEqualTo(28);
//             assertThat(aubejart.appearance().body()).isEqualTo(28);
//
//             assertThat(ephauge.name()).isEqualTo("Ephauge");
//             assertThat(ephauge.appearance().lookType()).isEqualTo(ActorLookType.EQUIPPED);
//             assertThat(ephauge.appearance().raceId()).isEqualTo(3);
//             assertThat(ephauge.appearance().faceId()).isEqualTo(0);
//             assertThat(ephauge.appearance().head()).isEqualTo(28);
//             assertThat(ephauge.appearance().body()).isEqualTo(28);
//
//             assertThat(sharedClientState.getRemoteEntities().values())
//                     .extracting(ClientState.RemoteEntityState::name)
//                     .doesNotContain("Aldo");
//
//             Path outPath = renderAndSaveLiveE2EFrame(
//                     230, charId,
//                     0.0f, -1.999f, 41.0f, 0.0f,
//                     MovementFlags.IDLE, 0.0f, 0.10f,
//                     0.0f, -1.999f, 41.0f,
//                     0.0f, 16.0f, 6.0f, 48.0f,
//                     Set.of(17719298L, 17719299L),
//                     "e2e_live_01_south_sandoria_world_spawn.png"
//             );
//
//             System.out.printf("[E2E-LIVE] Saved GL4.6 snapshot -> %s (%,d bytes, %d world actors)%n",
//                     outPath.getFileName(), Files.size(outPath), sharedInGameState.getWorldScene().getActors().size());
//         } finally {
//             managedEngine230.engine().removeEntityBySession(sessionId);
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Integration Scenario 2: Walk in Southern San d'Oria Market Square via MovementInputHandler")
//     void testE2EMovementAndRender() throws Exception {
//         long charId = insertCharacter("AdvMove", 230, -71.0f, 1.999f, -7.2f, 200.0f);
//         long sessionId = 99002L;
//         prepareClientForZone(230, -71.0f, 1.999f, -7.2f);
//
//         try (var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             managedEngine230.engine().registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 assertThat(managedEngine230.engine().getEntity(charId)).isNotNull();
//             });
//
//             advanceServerEntityWithInput(
//                     managedEngine230.engine(),
//                     harness,
//                     sharedInGameState.getWorldScene().getLoadedZone(),
//                     charId, sessionId,
//                     -71.4f, -8.4f,
//                     1L
//             );
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 var ent = managedEngine230.engine().getEntity(charId);
//                 assertThat(ent).isNotNull();
//                 assertThat(ent.getX()).isCloseTo(-71.4f, within(0.5f));
//                 assertThat(ent.getZ()).isCloseTo(-8.4f, within(0.5f));
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).containsKeys(17719304L, 17719303L, 17719326L);
//             });
//
//             var corua = sharedClientState.getRemoteEntities().get(17719304L);
//             var machielle = sharedClientState.getRemoteEntities().get(17719303L);
//             var raminel = sharedClientState.getRemoteEntities().get(17719326L);
//
//             assertThat(corua.name()).isEqualTo("Corua");
//             assertThat(corua.appearance().lookType()).isEqualTo(ActorLookType.STANDARD);
//             assertThat(corua.appearance().modelId()).isEqualTo(142);
//
//             assertThat(machielle.name()).isEqualTo("Machielle");
//             assertThat(machielle.appearance().lookType()).isEqualTo(ActorLookType.EQUIPPED);
//             assertThat(machielle.appearance().raceId()).isEqualTo(4);
//             assertThat(machielle.appearance().faceId()).isEqualTo(4);
//             assertThat(machielle.appearance().body()).isEqualTo(19);
//
//             assertThat(raminel.name()).isEqualTo("Raminel");
//             assertThat(raminel.appearance().lookType()).isEqualTo(ActorLookType.STANDARD);
//             assertThat(raminel.appearance().modelId()).isEqualTo(2474);
//             assertThat(raminel.y()).isCloseTo(2.000f, within(0.05f));
//             assertThat(sharedInGameState.getWorldScene().getCharacterAssetCache()
//                     .getOrLoadActor(FFXI_ROOT, raminel.appearance()).modelScale())
//                     .isCloseTo(0.95f, within(0.01f));
//
//             var playerState = managedEngine230.engine().getEntity(charId);
//             Path outPath = renderAndSaveLiveE2EFrame(
//                     230, charId,
//                     playerState.getX(), playerState.getY(), playerState.getZ(), 200.0f,
//                     MovementFlags.FORWARD, 2.5f, 0.25f,
//                     -69.8f, 1.999f, -7.2f,
//                     10.0f, 11.0f, 9.5f, 48.0f,
//                     Set.of(17719304L, 17719303L, 17719326L),
//                     "e2e_live_02_south_sandoria_npc_plaza.png"
//             );
//
//             assertThat(sharedInGameState.getWorldScene().getActor(17719326L).getVisualModel().getCharacter().modelScale())
//                     .isCloseTo(0.95f, within(0.01f));
//             System.out.printf("[E2E-LIVE] Saved GL4.6 snapshot -> %s (%,d bytes, %d world actors)%n",
//                     outPath.getFileName(), Files.size(outPath), sharedInGameState.getWorldScene().getActors().size());
//         } finally {
//             managedEngine230.engine().removeEntityBySession(sessionId);
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Integration Scenario 3: Rendezvous with canonical NPC Ceraule (ID 17719297), Rolandienne, and Repairer Moogle")
//     void testE2ECerauleRendezvousAndRender() throws Exception {
//         long charId = insertCharacter("AdvCeraule", 230, -84.5f, 1.999f, -32.8f, 222.0f);
//         long sessionId = 99003L;
//         prepareClientForZone(230, -84.5f, 1.999f, -32.8f);
//
//         try (var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             managedEngine230.engine().registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).containsKeys(17719297L, 17719638L, 17720019L);
//             });
//
//             assertThat(sharedClientState.getRemoteEntities()).doesNotContainKey(17719370L);
//             assertThat(sharedClientState.getRemoteEntities().values())
//                     .extracting(ClientState.RemoteEntityState::name)
//                     .doesNotContain("Claidie");
//
//             var ceraule = sharedClientState.getRemoteEntities().get(17719297L);
//             assertThat(ceraule.name()).isEqualTo("Ceraule");
//             assertThat(ceraule.appearance().lookType()).isEqualTo(ActorLookType.EQUIPPED);
//             assertThat(ceraule.appearance().raceId()).isEqualTo(3);
//             assertThat(ceraule.appearance().faceId()).isEqualTo(2);
//             assertThat(ceraule.appearance().head()).isEqualTo(12);
//             assertThat(ceraule.appearance().body()).isEqualTo(12);
//
//             var rolandienne = sharedClientState.getRemoteEntities().get(17719638L);
//             assertThat(rolandienne.name()).isEqualTo("Rolandienne");
//             assertThat(rolandienne.appearance().lookType()).isEqualTo(ActorLookType.EQUIPPED);
//
//             var repairerMoogle = sharedClientState.getRemoteEntities().get(17720019L);
//             assertThat(repairerMoogle.name()).isEqualTo("Repairer Moogle");
//             assertThat(repairerMoogle.appearance().lookType()).isEqualTo(ActorLookType.STANDARD);
//             assertThat(repairerMoogle.appearance().modelId()).isEqualTo(82);
//
//             Path outPath = renderAndSaveLiveE2EFrame(
//                     230, charId,
//                     -84.5f, 1.999f, -32.8f, 222.0f,
//                     MovementFlags.IDLE, 0.0f, 0.10f,
//                     -86.2f, 1.999f, -34.2f,
//                     185.0f, 15.0f, 5.8f, 48.0f,
//                     Set.of(17719297L, 17719638L, 17720019L),
//                     "e2e_live_03_south_sandoria_ceraule_rendezvous.png"
//             );
//
//             System.out.printf("[E2E-LIVE] Saved GL4.6 snapshot -> %s (%,d bytes, %d world actors)%n",
//                     outPath.getFileName(), Files.size(outPath), sharedInGameState.getWorldScene().getActors().size());
//         } finally {
//             managedEngine230.engine().removeEntityBySession(sessionId);
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Integration Scenario 4: Lower Jeuno (Zone 245) rendezvous with canonical standard NPC Aldo (model 78)")
//     void testE2ELowerJeunoAldoRendezvous() throws Exception {
//         long spawnable245 = npcRepo.findByZoneId(245).stream().filter(NpcSpawnFilter::shouldSpawn).count();
//         assertThat(spawnable245).as("Zone 245 Flyway filtered spawnable NPC count").isEqualTo(123L);
//
//         long charId = insertCharacter("AdvAldo", 245, 19.5f, 3.899f, -59.5f, 142.0f);
//         long sessionId = 99004L;
//         prepareClientForZone(245, 19.5f, 3.899f, -59.5f);
//
//         try (var managed245 = createAndStartZoneEngine(245, 9001);
//              var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             managed245.engine().registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).containsKey(17780743L);
//             });
//
//             var aldo = sharedClientState.getRemoteEntities().get(17780743L);
//             assertThat(aldo.name()).isEqualTo("Aldo");
//             assertThat(aldo.appearance().lookType()).isEqualTo(ActorLookType.STANDARD);
//             assertThat(aldo.appearance().modelId()).isEqualTo(78);
//
//             Path outPath = renderAndSaveLiveE2EFrame(
//                     245, charId,
//                     19.5f, 3.899f, -59.5f, 142.0f,
//                     MovementFlags.IDLE, 0.0f, 0.10f,
//                     20.3f, 3.899f, -60.6f,
//                     125.0f, 15.0f, 3.9f, 48.0f,
//                     Set.of(17780743L),
//                     "e2e_live_04_lower_jeuno_aldo.png"
//             );
//
//             System.out.printf("[E2E-LIVE] Saved GL4.6 snapshot -> %s (%,d bytes, %d world actors)%n",
//                     outPath.getFileName(), Files.size(outPath), sharedInGameState.getWorldScene().getActors().size());
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Walkthrough Scenario 5: Northern San d'Oria (Zone 231) live server-client city walkthrough")
//     void testE2ENorthernSanDoriaCityWalkthrough() throws Exception {
//         List<WalkthroughStep> steps = List.of(
//                 new WalkthroughStep("walkthrough_231_01_spawn_south_gate", "Spawn at South San d'Oria Gate Portal", 0.0f, -26.0f, 0.0f, 0, 0.0f, 0.0f, 0.0f, 22.0f, 6.0f),
//                 new WalkthroughStep("walkthrough_231_02_blend_idle_to_walk_50", "Initiating Forward Stride | IDLE to WALK Blend", 0.0f, -22.0f, 0.0f, MovementFlags.FORWARD, 2.5f, 0.133f, 0.0f, 21.0f, 5.8f),
//                 new WalkthroughStep("walkthrough_231_03_walk_rue_du_bois", "Striding Down Rue du Bois | Full WALK Locomotion", 0.0f, -6.0f, 0.0f, MovementFlags.FORWARD, 2.5f, 0.20f, 0.0f, 20.0f, 5.5f),
//                 new WalkthroughStep("walkthrough_231_04_crossroads_shoulder_orbit", "Victory Square Crossroads | 3/4 Shoulder Orbit", 0.0f, 16.0f, 0.0f, MovementFlags.FORWARD, 2.5f, 0.20f, 35.0f, 18.0f, 6.0f),
//                 new WalkthroughStep("walkthrough_231_05_blend_walk_to_idle_50", "Arriving at Plaza | WALK to IDLE Deceleration", 5.0f, 32.0f, 0.0f, 0, 0.0f, 0.133f, 20.0f, 26.0f, 6.8f),
//                 new WalkthroughStep("walkthrough_231_06_victory_square_pause", "Victory Square Plaza | Settled IDLE Overview", 5.0f, 36.0f, 0.0f, 0, 0.0f, 0.20f, 20.0f, 30.0f, 7.5f),
//                 new WalkthroughStep("walkthrough_231_07_turn_idle_to_run_50", "Turning Toward Cathedral | IDLE to RUN Sprint Blend", 35.0f, 52.0f, 45.0f, MovementFlags.FORWARD, 5.0f, 0.133f, 45.0f, 20.0f, 5.5f),
//                 new WalkthroughStep("walkthrough_231_08_run_cathedral_promenade", "Cathedral Promenade Sprint | Full Athletic RUN", 70.0f, 70.0f, 45.0f, MovementFlags.FORWARD, 5.0f, 0.25f, 45.0f, 18.0f, 5.2f),
//                 new WalkthroughStep("walkthrough_231_09_run_to_walk_50", "Cathedral Approach Close-Up | RUN to WALK Transition", 86.0f, 80.0f, 45.0f, MovementFlags.FORWARD, 2.5f, 0.133f, 45.0f, 16.0f, 3.8f),
//                 new WalkthroughStep("walkthrough_231_10_cathedral_steps_hero", "Cathedral Grand Steps | Low Hero Angle", 93.0f, 87.0f, 45.0f, 0, 0.0f, 0.30f, 45.0f, 8.0f, 5.0f),
//                 new WalkthroughStep("walkthrough_231_11_cathedral_court_tactical", "Grand Cathedral Court | Tactical Overhead View", 93.0f, 87.0f, 45.0f, 0, 0.0f, 0.10f, 45.0f, 50.0f, 14.0f)
//         );
//
//         try (var managed231 = createAndStartZoneEngine(231, 9002)) {
//             executeLiveWalkthroughSequence(231, managed231.engine(), "AdvNSD", 0.0f, 99005L, steps);
//         }
//     }
//
//     @Test
//     @DisplayName("E2E Walkthrough Scenario 6: Southern San d'Oria (Zone 230) live server-client city walkthrough")
//     void testE2ESouthernSanDoriaCityWalkthrough() throws Exception {
//         List<WalkthroughStep> steps = List.of(
//                 new WalkthroughStep("walkthrough_230_01_spawn_ronfaure_gate", "Spawn at West Ronfaure Gate | South San d'Oria", 0.0f, 42.0f, 180.0f, 0, 0.0f, 0.0f, 180.0f, 22.0f, 6.0f),
//                 new WalkthroughStep("walkthrough_230_02_blend_idle_to_walk_50", "Initiating Southbound Walk | IDLE to WALK Blend", 0.0f, 35.0f, 180.0f, MovementFlags.FORWARD, 2.5f, 0.133f, 180.0f, 21.0f, 5.8f),
//                 new WalkthroughStep("walkthrough_230_03_walk_commercial_avenue", "Walking South Along King's Square Avenue", 0.0f, 15.0f, 180.0f, MovementFlags.FORWARD, 2.5f, 0.25f, 180.0f, 20.0f, 5.5f),
//                 new WalkthroughStep("walkthrough_230_04_fountain_square_approach", "Approaching Auction House Plaza | 3/4 Shoulder View", 3.0f, -5.0f, 180.0f, MovementFlags.FORWARD, 2.5f, 0.20f, 215.0f, 18.0f, 6.0f),
//                 new WalkthroughStep("walkthrough_230_05_blend_walk_to_idle_50", "Halting Before Auction House | WALK to IDLE Deceleration", 5.0f, -15.0f, 180.0f, 0, 0.0f, 0.133f, 180.0f, 16.0f, 5.6f),
//                 new WalkthroughStep("walkthrough_230_06_grand_fountain_pause", "Southern San d'Oria Auction House | Frontal Resting View", 5.0f, -20.0f, 180.0f, 0, 0.0f, 0.25f, 0.0f, 14.0f, 5.5f)
//         );
//
//         executeLiveWalkthroughSequence(230, managedEngine230.engine(), "AdvSSD", -1.999f, 99006L, steps);
//     }
//
//     @Test
//     @DisplayName("E2E Diurnal Scenario 7: Northern San d'Oria Victory Square across Dawn, Noon, Dusk & Midnight with live NPCs and shadows")
//     void testNorthernSanDoriaDiurnalCycleWithLiveNpcsAndShadows() throws Exception {
//         long charId = insertCharacter("AdvDiurnal", 231, 5.0f, 0.499f, 30.0f, 0.0f);
//         long sessionId = 99007L;
//         prepareClientForZone(231, 5.0f, 0.499f, 30.0f);
//
//         try (var managed231 = createAndStartZoneEngine(231, 9003);
//              var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             managed231.engine().registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 assertThat(managed231.engine().getEntity(charId)).isNotNull();
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).isNotEmpty();
//             });
//
//             long now = System.currentTimeMillis();
//             sharedClientState.updatePosition(5.0f, 0.499f, 30.0f, 0.0f, 0.0f, 1L);
//             RemoteActorSynchronizer.syncActors(sharedInGameState.getWorldScene(), sharedClientState, FFXI_ROOT, 0.0f, 0, now);
//
//             sharedCamera.setMode(CameraMode.THIRD_PERSON);
//             sharedCamera.setFov(50.0f);
//             sharedCamera.setNearPlane(0.2f);
//             sharedCamera.setFarPlane(2000.0f);
//             sharedCamera.setTarget(5.0f, 0.499f, 30.0f);
//             sharedCamera.setTargetOffsetY(1.0f);
//             sharedCamera.setYaw(15.0f);
//             sharedCamera.setPitch(20.0f);
//             sharedCamera.setDistance(8.5f);
//
//             record DiurnalStop(String suffix, float hour) {}
//             List<DiurnalStop> stops = List.of(
//                     new DiurnalStop("dawn", 6.0f),
//                     new DiurnalStop("noon", 12.0f),
//                     new DiurnalStop("dusk", 18.5f),
//                     new DiurnalStop("midnight", 0.0f)
//             );
//
//             Map<String, BufferedImage> images = new HashMap<>();
//             WorldScene scene = sharedInGameState.getWorldScene();
//             scene.setEnableShadows(false);
//             scene.setEnableSsao(false);
//             scene.setEnableActorShadows(true);
//
//             for (DiurnalStop stop : stops) {
//                 sharedInGameState.getHudOverlay().setManualTimeOverride(true);
//                 sharedInGameState.getHudOverlay().setManualTimeHour(stop.hour());
//                 BufferedImage snapshot = sharedInGameState.captureViewportFrame(WIDTH, HEIGHT, 0.05f, now);
//                 SnapshotAssertions.assertNoGlErrors("diurnal_231_" + stop.suffix());
//                 SnapshotAssertions.assertNonUniformImage(snapshot, "diurnal_231_" + stop.suffix());
//                 Path outPath = ScreenshotCapture.saveBufferedImage(snapshot, "diurnal_231_victory_square_" + stop.suffix());
//                 SnapshotAssertions.assertValidSnapshotFile(outPath, 50_000);
//                 images.put(stop.suffix(), snapshot);
//             }
//
//             SnapshotAssertions.assertImagesDiffer(
//                     images.get("noon"),
//                     images.get("midnight"),
//                     "diurnal 231 noon vs midnight"
//             );
//             SnapshotAssertions.assertImagesDiffer(
//                     images.get("dawn"),
//                     images.get("noon"),
//                     "diurnal 231 dawn vs noon"
//             );
//         } finally {
//             sharedInGameState.getHudOverlay().setManualTimeHour(12.0f);
//         }
//     }
//
//     private static void executeLiveWalkthroughSequence(
//             int zoneId,
//             ZoneSimulationEngine engine,
//             String charName,
//             float startY,
//             long sessionId,
//             List<WalkthroughStep> steps
//     ) throws Exception {
//         WalkthroughStep first = steps.getFirst();
//         long charId = insertCharacter(charName, zoneId, first.worldX(), startY, first.worldZ(), first.playerYaw());
//         prepareClientForZone(zoneId, first.worldX(), startY, first.worldZ());
//         LoadedZone zone = sharedInGameState.getWorldScene().getLoadedZone();
//         assertNotNull(zone, "Zone must be loaded in WorldScene: " + zoneId);
//
//         try (var harness = ClientSessionHarness.create(sharedClientState, sharedMovementHandler)) {
//             engine.registerSessionEntity(sessionId, charId, harness.ctx());
//
//             await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
//                 assertThat(engine.getEntity(charId)).isNotNull();
//                 harness.drainPackets();
//                 assertThat(sharedClientState.getRemoteEntities()).isNotEmpty();
//             });
//
//             int stepNum = 1;
//             int totalSteps = steps.size();
//             long clientTick = 1L;
//             for (WalkthroughStep step : steps) {
//                 clientTick = advanceServerEntityWithInput(
//                         engine, harness, zone, charId, sessionId,
//                         step.worldX(), step.worldZ(), clientTick
//                 );
//
//                 long settleTargetTick = engine.getCurrentTick().get() + 2L;
//                 await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
//                     assertThat(engine.getCurrentTick().get()).isGreaterThanOrEqualTo(settleTargetTick);
//                     harness.drainPackets();
//                     assertThat(sharedClientState.getRemoteEntities()).isNotEmpty();
//                 });
//
//                 var serverEntity = engine.getEntity(charId);
//                 assertNotNull(serverEntity, "Server entity must exist at step " + step.id());
//                 double remaining = Math.hypot(serverEntity.getX() - step.worldX(), serverEntity.getZ() - step.worldZ());
//                 assertThat(remaining)
//                         .as("Walkthrough step %s should arrive legitimately at (%.1f, %.1f) without teleport",
//                                 step.id(), step.worldX(), step.worldZ())
//                         .isLessThanOrEqualTo(1.5);
//
//                 float px = serverEntity.getX();
//                 float py = serverEntity.getY();
//                 float pz = serverEntity.getZ();
//
//                 Path outPath = renderAndSaveLiveE2EFrame(
//                         zoneId, charId,
//                         px, py, pz, step.playerYaw(),
//                         step.movementFlags(), step.horizontalSpeed(), step.updateDt(),
//                         px, py, pz,
//                         step.camYaw(), step.camPitch(), step.camDist(), step.fovDegrees(),
//                         Set.of(),
//                         step.id()
//                 );
//                 System.out.printf("[E2E-WALKTHROUGH] Step %d/%d '%s' @ (%.2f, %.2f, %.2f) | AoI NPCs=%d | Saved -> %s (%,d bytes)%n",
//                         stepNum, totalSteps, step.title(), px, py, pz, sharedClientState.getRemoteEntities().size(),
//                         outPath.getFileName(), Files.size(outPath));
//                 stepNum++;
//             }
//         } finally {
//             engine.removeEntityBySession(sessionId);
//         }
//     }
//
//     private static long advanceServerEntityWithInput(
//             ZoneSimulationEngine engine,
//             ClientSessionHarness harness,
//             LoadedZone zone,
//             long charId,
//             long sessionId,
//             float targetX,
//             float targetZ,
//             long clientTick
//     ) {
//         long simNowMs = 1000L;
//         for (int iter = 0; iter < 300; iter++) {
//             var ent = engine.getEntity(charId);
//             if (ent == null) {
//                 break;
//             }
//             float curX = ent.getX();
//             float curY = ent.getY();
//             float curZ = ent.getZ();
//             float dx = targetX - curX;
//             float dz = targetZ - curZ;
//             float dist = (float) Math.hypot(dx, dz);
//             if (dist <= 0.35f) {
//                 break;
//             }
//
//             float headingYaw = normalizeDegrees((float) Math.toDegrees(Math.atan2(dx, dz)));
//             sharedCamera.setMode(CameraMode.THIRD_PERSON);
//             sharedCamera.setYaw(headingYaw);
//
//             var moveResult = sharedMovementHandler.compute(
//                     true, false, false, false, false,
//                     sharedCamera, curX, curY, curZ,
//                     ent.getYaw(), 0.0f, 0.05f, simNowMs,
//                     zone.collisionSystem()
//             );
//             simNowMs += MovementInputHandler.PACKET_DISPATCH_INTERVAL_MS;
//
//             PlayerMovementRequest moveReq = new PlayerMovementRequest(
//                     moveResult.simX(), moveResult.simY(), moveResult.simZ(),
//                     moveResult.vx(), moveResult.vy(), moveResult.vz(),
//                     moveResult.yaw(), moveResult.pitch(),
//                     moveResult.moveFlags(),
//                     clientTick++
//             );
//             engine.enqueueMovement(harness.ctx(), sessionId, charId, moveReq);
//
//             long waitTick = engine.getCurrentTick().get() + 1L;
//             await().atMost(2, TimeUnit.SECONDS).untilAsserted(() ->
//                     assertThat(engine.getCurrentTick().get()).isGreaterThanOrEqualTo(waitTick)
//             );
//             harness.drainPackets();
//         }
//         return clientTick;
//     }
//
//     private static Path renderAndSaveLiveE2EFrame(
//             int zoneId,
//             long charId,
//             float playerX,
//             float playerY,
//             float playerZ,
//             float playerYaw,
//             int moveFlags,
//             float moveSpeed,
//             float stepDt,
//             float targetX,
//             float targetY,
//             float targetZ,
//             float camYaw,
//             float camPitch,
//             float camDist,
//             float fovDegrees,
//             Set<Long> requiredEntityIds,
//             String outputFilename
//     ) throws Exception {
//         if (sharedInGameState.getCurrentZoneId() != zoneId) {
//             prepareClientForZone(zoneId, playerX, playerY, playerZ);
//         }
//
//         WorldScene scene = sharedInGameState.getWorldScene();
//         long now = System.currentTimeMillis();
//         sharedClientState.updatePosition(playerX, playerY, playerZ, playerYaw, 0.0f, 0L);
//         RemoteActorSynchronizer.syncActors(scene, sharedClientState, FFXI_ROOT, moveSpeed, moveFlags, now);
//
//         for (Long reqId : requiredEntityIds) {
//             var actor = scene.getActor(reqId);
//             assertNotNull(actor, "Required streamed actor missing from WorldScene: " + reqId);
//             assertNotNull(actor.getVisualModel(), "Required streamed actor missing visual model: " + reqId);
//         }
//
//         sharedCamera.setMode(CameraMode.THIRD_PERSON);
//         sharedCamera.setFov(fovDegrees);
//         sharedCamera.setNearPlane(0.2f);
//         sharedCamera.setFarPlane(2000.0f);
//         sharedCamera.setTarget(targetX, targetY, targetZ);
//         sharedCamera.setTargetOffsetY(1.0f);
//         sharedCamera.setYaw(camYaw);
//         sharedCamera.setPitch(camPitch);
//         sharedCamera.setDistance(camDist);
//
//         sharedInGameState.getHudOverlay().setManualTimeOverride(true);
//         sharedInGameState.getHudOverlay().setManualTimeHour(12.0f);
//
//         BufferedImage snapshot = sharedInGameState.captureViewportFrame(WIDTH, HEIGHT, stepDt, now);
//         SnapshotAssertions.assertNoGlErrors(outputFilename);
//         SnapshotAssertions.assertNonUniformImage(snapshot, outputFilename);
//         Path outPath = ScreenshotCapture.saveBufferedImage(snapshot, outputFilename);
//         SnapshotAssertions.assertValidSnapshotFile(outPath, 50_000);
//         return outPath;
//     }
//
//     private static void prepareClientForZone(int zoneId, float spawnX, float spawnY, float spawnZ) {
//         sharedClientState.clearRemoteEntities();
//         sharedClientState.setCurrentZoneId(zoneId);
//         if (sharedInGameState.getCurrentZoneId() != zoneId) {
//             sharedInGameState.handleZoneTransfer(
//                     new ZoneTransferNotification(zoneId, "127.0.0.1", 9000, spawnX, spawnY, spawnZ)
//             );
//         }
//         sharedMovementHandler.setPosition(spawnX, spawnY, spawnZ);
//         sharedClientState.updatePosition(spawnX, spawnY, spawnZ, 0.0f, 0.0f, 0L);
//         sharedCamera.setTarget(spawnX, spawnY, spawnZ);
//     }
//
//     private static long insertCharacter(String name, int zoneId, float x, float y, float z, float yaw) {
//         Instant now = Instant.now();
//         CharacterRecord saved = charRepo.save(new CharacterRecord(
//                 testAccountId, 0L, 1, name, RaceId.HUME_MALE, (short) 0, (short) 2, (short) 1,
//                 (short) 1, NationId.SAN_D_ORIA, JobId.WARRIOR, (short) 1, (short) 0, (short) 0,
//                 zoneId, x, y, z, yaw, 0.0f,
//                 zoneId, x, y, z, now
//         ));
//         return saved.characterId();
//     }
//
//     private static ManagedZoneEngine createAndStartZoneEngine(int zoneId, int port) {
//         ZoneServerProperties props = new ZoneServerProperties();
//         props.setHost("127.0.0.1");
//         props.setPort(port);
//         props.setZoneId(zoneId);
//         props.setCollisionEnabled(true);
//         props.setMaxStepHeight(1.2f);
//         props.setMaxJumpHeight(3.5f);
//
//         SpatialGrid spatialGrid = new SpatialGrid();
//         VirtualThreadTaskDispatcher dispatcher = new VirtualThreadTaskDispatcher();
//         ZoneCollisionService collisionService = new ZoneCollisionService(props);
//         collisionService.init();
//
//         List<NpcRecord> zoneNpcs = npcRepo.findByZoneId(zoneId);
//         assertThat(zoneNpcs).as("Flyway Postgres NPC rows for zone " + zoneId).isNotEmpty();
//
//         ZoneSimulationEngine engine = new ZoneSimulationEngine(
//                 props, spatialGrid, charRepo, zoneLineRepo, dispatcher, collisionService, new NpcPatrolSimulation(), npcRepo
//         );
//         engine.start();
//         return new ManagedZoneEngine(engine, dispatcher);
//     }
//
//     private static float normalizeDegrees(float deg) {
//         deg %= 360.0f;
//         return deg < 0.0f ? deg + 360.0f : deg;
//     }
// }

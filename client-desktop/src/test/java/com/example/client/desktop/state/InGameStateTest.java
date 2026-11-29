package com.example.client.desktop.state;

import com.example.asset.config.FfxiPathConfig;
import com.example.client.desktop.camera.Camera;
import com.example.client.desktop.scene.SceneCamera;
import com.example.client.desktop.engine.services.state.ApplicationStateService;
import com.example.client.desktop.engine.services.window.WindowService;
import com.example.client.desktop.input.MovementInputHandler;
import com.example.client.desktop.net.DesktopKeepAliveService;
import com.example.client.desktop.net.DesktopNetworkAdapter;
import com.example.client.desktop.ui.DebugLogPanel;
import com.example.client.desktop.ui.InGamePanel;
import com.example.client.desktop.ui.radar.WorldRadarPanel;
import com.example.client.state.ClientState;
import io.micronaut.context.BeanProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class InGameStateTest {

//     @Test
//     @DisplayName("InGameState can locate and read South San d'Oria DAT bytes")
//     void testLoadZoneBytes() {
//         assumeTrue(FfxiPathConfig.resolveRomFile("ROM/1/31.DAT").isPresent(),
//                 "Retail FFXI ROM/1/31.DAT not found under " + FfxiPathConfig.resolveFfxiInstallDirectory());
//         InGameState state = createTestState(0L);
//         byte[] bytes = state.loadZoneBytes(230);
//
//         assertNotNull(bytes, "Zone 230 DAT bytes should be resolved");
//         assertTrue(bytes.length > 1000, "Zone 230 DAT bytes should contain valid file data");
//     }
//
//     @Test
//     @DisplayName("InGameState can locate and read West Ronfaure DAT bytes")
//     void testLoadZoneBytesWestRonfaure() throws Exception {
//         Path romPath = FfxiPathConfig.resolveRomFile("ROM/0/120.DAT").orElse(null);
//         assumeTrue(romPath != null,
//                 "Retail FFXI ROM/0/120.DAT not found under " + FfxiPathConfig.resolveFfxiInstallDirectory());
//         InGameState state = createTestState(0L);
//         byte[] bytes = state.loadZoneBytes(100);
//
//         assertNotNull(bytes, "Zone 100 DAT bytes should be resolved");
//         assertArrayEquals(Files.readAllBytes(romPath), bytes,
//                 "Zone 100 DAT bytes must match retail West Ronfaure ROM/0/120.DAT");
//     }

    @Test
    @DisplayName("InGameState processes ZoneTransferNotification updating zone, spawn coordinates, camera, and clearing remote actors")
    void testHandleZoneTransferNotification() {
        ClientState clientState = new ClientState();
        clientState.addOrUpdateRemoteEntity(new com.example.zone.dto.EntitySpawnRecord(
                999L, "OldEntity", (short) 1, (short) 0, 10, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f,
                com.example.zone.dto.ActorAppearance.forPlayer(1, 1, 0)
        ));
        MovementInputHandler movementHandler = new MovementInputHandler();
        SceneCamera camera = new SceneCamera();
        InGameState state = createTestState(0L, clientState, movementHandler, camera, Mockito.mock(DesktopKeepAliveService.class), Mockito.mock(DesktopNetworkAdapter.class));
        state.init(100L, 200L, "Aldo", 230, 5000L);
        state.onEnter();

        com.example.world.dto.ZoneTransferNotification transfer = new com.example.world.dto.ZoneTransferNotification(
                100, "127.0.0.1", 9001, 15.5f, 2.0f, -42.0f
        );

        state.onHandlePacket(transfer);

        assertEquals(100, state.getCurrentZoneId());
        assertEquals(15.5f, clientState.getX(), 1e-4f);
        assertEquals(2.0f, clientState.getY(), 1e-4f);
        assertEquals(-42.0f, clientState.getZ(), 1e-4f);
        assertEquals(15.5f, movementHandler.getSimX(), 1e-4f);
        assertEquals(2.0f, movementHandler.getSimY(), 1e-4f);
        assertEquals(-42.0f, movementHandler.getSimZ(), 1e-4f);
        assertEquals(15.5f, camera.getTargetX(), 1e-4f);
        assertEquals(2.0f, camera.getTargetY(), 1e-4f);
        assertEquals(-42.0f, camera.getTargetZ(), 1e-4f);
        assertTrue(clientState.getRemoteEntities().isEmpty());
    }

//     @Test
//     @DisplayName("InGameState manages lifecycle side effects headlessly when handle is 0")
//     void testHeadlessUpdateDoesNotThrow() {
//         ClientState clientState = new ClientState();
//         clientState.setCurrentZoneId(230);
//         clientState.addOrUpdateRemoteEntity(new com.example.zone.dto.EntitySpawnRecord(
//                 999L, "Npc", (short) 1, (short) 0, 1, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f,
//                 com.example.zone.dto.ActorAppearance.forPlayer(1, 1, 0)
//         ));
//         DesktopKeepAliveService keepAlive = Mockito.mock(DesktopKeepAliveService.class);
//         DesktopNetworkAdapter networkAdapter = Mockito.mock(DesktopNetworkAdapter.class);
//         InGameState state = createTestState(0L, clientState, new MovementInputHandler(), new SceneCamera(), keepAlive, networkAdapter);
//         state.init(100L, 200L, "Aldo", 230, 5000L);
//
//         state.onEnter();
//         Mockito.verify(keepAlive).start("200", 5000L);
//         Mockito.verify(networkAdapter).sendMovement(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, com.example.common.protocol.MovementFlags.IDLE, 0L);
//
//         state.onUpdate(0.016f);
//         state.onExit();
//         Mockito.verify(keepAlive).stop();
//         assertTrue(clientState.getRemoteEntities().isEmpty());
//     }
//
//     @Test
//     @DisplayName("InGameState wires panel.isMapToggleRequested() to inGameMapPanel.toggle() and handles PongMessage cleanly")
//     void testMapToggleIntentAndSinglePongHandling() {
//         InGamePanel panel = Mockito.mock(InGamePanel.class);
//         Mockito.when(panel.isMapToggleRequested()).thenReturn(true);
//         Mockito.when(panel.getWarpRequestedZoneId()).thenReturn(-1);
//         WorldRadarPanel radarPanel = Mockito.mock(WorldRadarPanel.class);
//         Mockito.when(radarPanel.getConfig()).thenReturn(new com.example.client.desktop.ui.radar.RadarViewportConfig());
//         DebugLogPanel debugLog = Mockito.mock(DebugLogPanel.class);
//         DesktopKeepAliveService keepAlive = Mockito.mock(DesktopKeepAliveService.class);
//         ClientState clientState = new ClientState();
//         DesktopNetworkAdapter networkAdapter = Mockito.mock(DesktopNetworkAdapter.class);
//         ApplicationStateService stateService = Mockito.mock(ApplicationStateService.class);
//         WindowService windowService = Mockito.mock(WindowService.class);
//         Mockito.when(windowService.getHandle()).thenReturn(0L);
//         MovementInputHandler movementHandler = new MovementInputHandler();
//         Camera camera = new SceneCamera();
//         @SuppressWarnings("unchecked")
//         BeanProvider<UnauthenticatedState> unauthProvider = Mockito.mock(BeanProvider.class);
//         @SuppressWarnings("unchecked")
//         BeanProvider<AuthenticatedState> authProvider = Mockito.mock(BeanProvider.class);
//         @SuppressWarnings("unchecked")
//         BeanProvider<CharacterSelectedState> selectedProvider = Mockito.mock(BeanProvider.class);
//         com.example.client.desktop.ui.map.InGameMapPanel mapPanel = Mockito.mock(com.example.client.desktop.ui.map.InGameMapPanel.class);
//
//         InGameState state = new InGameState(
//                 panel, radarPanel, debugLog, keepAlive, clientState,
//                 networkAdapter, stateService, windowService, movementHandler,
//                 camera, unauthProvider, authProvider, selectedProvider,
//                 mapPanel
//         );
//         assertSame(camera, state.getWorldScene().getCamera(), "InGameState and WorldScene must share the same SceneCamera instance");
//         state.init(100L, 200L, "Aldo", 230, 5000L);
//         state.onEnter();
//         state.onUpdate(0.016f);
//
//         Mockito.verify(mapPanel, Mockito.times(1)).toggle();
//
//         com.example.common.dto.PongMessage pong = new com.example.common.dto.PongMessage(1000L, "ping-200");
//         state.onHandlePacket(pong);
//         Mockito.verify(keepAlive, Mockito.times(1)).handlePong(pong);
//     }
//
//     @Test
//     @DisplayName("DebugLogPanel capture intents are drained cleanly by InGameState in headless mode")
//     void testDebugLogCaptureIntentsDrainedHeadlessly() {
//         InGamePanel panel = Mockito.mock(InGamePanel.class);
//         Mockito.when(panel.getWarpRequestedZoneId()).thenReturn(-1);
//         WorldRadarPanel radarPanel = Mockito.mock(WorldRadarPanel.class);
//         Mockito.when(radarPanel.getConfig()).thenReturn(new com.example.client.desktop.ui.radar.RadarViewportConfig());
//         DebugLogPanel debugLog = Mockito.spy(new DebugLogPanel());
//         Mockito.doNothing().when(debugLog).render();
//         DesktopKeepAliveService keepAlive = Mockito.mock(DesktopKeepAliveService.class);
//         ClientState clientState = new ClientState();
//         DesktopNetworkAdapter networkAdapter = Mockito.mock(DesktopNetworkAdapter.class);
//         ApplicationStateService stateService = Mockito.mock(ApplicationStateService.class);
//         WindowService windowService = Mockito.mock(WindowService.class);
//         Mockito.when(windowService.getHandle()).thenReturn(0L);
//         MovementInputHandler movementHandler = new MovementInputHandler();
//         Camera camera = new SceneCamera();
//         @SuppressWarnings("unchecked")
//         BeanProvider<UnauthenticatedState> unauthProvider = Mockito.mock(BeanProvider.class);
//         @SuppressWarnings("unchecked")
//         BeanProvider<AuthenticatedState> authProvider = Mockito.mock(BeanProvider.class);
//         @SuppressWarnings("unchecked")
//         BeanProvider<CharacterSelectedState> selectedProvider = Mockito.mock(BeanProvider.class);
//         com.example.client.desktop.ui.map.InGameMapPanel mapPanel = Mockito.mock(com.example.client.desktop.ui.map.InGameMapPanel.class);
//
//         InGameState state = new InGameState(
//                 panel, radarPanel, debugLog, keepAlive, clientState,
//                 networkAdapter, stateService, windowService, movementHandler,
//                 camera, unauthProvider, authProvider, selectedProvider,
//                 mapPanel
//         );
//         assertSame(camera, state.getWorldScene().getCamera(), "InGameState and WorldScene must share the same SceneCamera instance");
//         state.init(100L, 200L, "Aldo", 230, 5000L);
//         state.onEnter();
//
//         debugLog.requestScreenshot();
//         debugLog.requestRenderDocCapture();
//         assertTrue(debugLog.isScreenshotRequested());
//         assertTrue(debugLog.isRenderDocCaptureRequested());
//
//         assertDoesNotThrow(() -> state.onUpdate(0.016f));
//
//         assertFalse(debugLog.isScreenshotRequested(), "DebugLogPanel screenshot intent must be cleared");
//         assertFalse(debugLog.isRenderDocCaptureRequested(), "DebugLogPanel RenderDoc intent must be cleared");
//         assertTrue(debugLog.getLinesSnapshot().stream().anyMatch(line -> line.contains("Screenshot skipped")),
//                 "Headless screenshot intent should record skip message");
//         assertTrue(debugLog.getLinesSnapshot().stream().anyMatch(line -> line.contains("RenderDoc")),
//                 "Headless RenderDoc intent should record capture status");
//         state.onExit();
//     }

    private InGameState createTestState(long windowHandle) {
        return createTestState(
                windowHandle,
                new ClientState(),
                new MovementInputHandler(),
                new SceneCamera(),
                Mockito.mock(DesktopKeepAliveService.class),
                Mockito.mock(DesktopNetworkAdapter.class)
        );
    }

    @SuppressWarnings("unchecked")
    private InGameState createTestState(
            long windowHandle,
            ClientState clientState,
            MovementInputHandler movementHandler,
            SceneCamera camera,
            DesktopKeepAliveService keepAlive,
            DesktopNetworkAdapter networkAdapter
    ) {
        InGamePanel panel = Mockito.mock(InGamePanel.class);
        Mockito.when(panel.getWarpRequestedZoneId()).thenReturn(-1);
        WorldRadarPanel radarPanel = Mockito.mock(WorldRadarPanel.class);
        Mockito.when(radarPanel.getConfig()).thenReturn(new com.example.client.desktop.ui.radar.RadarViewportConfig());
        DebugLogPanel debugLog = Mockito.mock(DebugLogPanel.class);
        ApplicationStateService stateService = Mockito.mock(ApplicationStateService.class);
        WindowService windowService = Mockito.mock(WindowService.class);
        Mockito.when(windowService.getHandle()).thenReturn(windowHandle);
        BeanProvider<UnauthenticatedState> unauthProvider = Mockito.mock(BeanProvider.class);
        BeanProvider<AuthenticatedState> authProvider = Mockito.mock(BeanProvider.class);
        BeanProvider<CharacterSelectedState> selectedProvider = Mockito.mock(BeanProvider.class);
        com.example.client.desktop.ui.map.InGameMapPanel mapPanel = Mockito.mock(com.example.client.desktop.ui.map.InGameMapPanel.class);

        return new InGameState(
                panel, radarPanel, debugLog, keepAlive, clientState,
                networkAdapter, stateService, windowService, movementHandler,
                camera, unauthProvider, authProvider, selectedProvider,
                mapPanel
        );
    }
}

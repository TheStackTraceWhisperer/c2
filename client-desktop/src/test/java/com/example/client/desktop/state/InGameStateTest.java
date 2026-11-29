package com.example.client.desktop.state;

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

import static org.junit.jupiter.api.Assertions.*;

class InGameStateTest {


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

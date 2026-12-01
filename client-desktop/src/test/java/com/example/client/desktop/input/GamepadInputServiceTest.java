package com.example.client.desktop.input;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GamepadInputServiceTest {

    private static GamepadBackend.RawPollData sample(
            int jid,
            String name,
            float lx, float ly,
            float rx, float ry,
            float lt, float rt,
            boolean jump,
            boolean camReset,
            boolean toggleMap,
            boolean toggleEquip
    ) {
        return new GamepadBackend.RawPollData(
                jid, name, true,
                lx, ly, rx, ry,
                lt, rt,
                jump,
                false, false,
                camReset,
                false, false,
                toggleMap,
                toggleEquip
        );
    }

    @Test
    @DisplayName("Service runs at executionOrder Integer.MIN_VALUE + 4 and starts disconnected when no pad present")
    void executionOrderAndDisconnectedDefault() {
        GamepadBackend backend = mock(GamepadBackend.class);
        when(backend.poll(anyInt())).thenReturn(null);

        GamepadInputService service = new GamepadInputService(backend);
        assertEquals(Integer.MIN_VALUE + 4, service.executionOrder());

        service.start();
        assertEquals(GamepadSnapshot.DISCONNECTED, service.getSnapshot());
        assertFalse(service.getSnapshot().connected());
        assertTrue(service.drainHotPlugEvents().isEmpty());
    }

    @Test
    @DisplayName("Button rising-edge flags fire only on initial press frame and re-arm after release")
    void risingEdgeDetectionAcrossFrames() {
        GamepadBackend backend = mock(GamepadBackend.class);
        GamepadInputService service = new GamepadInputService(backend);

        // Frame 1: jump, camera reset, map toggle, equip debug toggle all pressed
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox Controller", 0f, -1f, 0f, 0f, -1f, -1f, true, true, true, true)
        );
        service.start();

        GamepadSnapshot f1 = service.getSnapshot();
        assertTrue(f1.connected());
        assertEquals(1.0f, f1.moveY(), 1e-4f);
        assertTrue(f1.jumpPressed());
        assertTrue(f1.jumpJustPressed());
        assertTrue(f1.cameraResetJustPressed());
        assertTrue(f1.toggleMapJustPressed());
        assertTrue(f1.toggleEquipDebugJustPressed());

        // Frame 2: buttons held -> jumpPressed stays true, all *JustPressed edges become false
        service.update();
        GamepadSnapshot f2 = service.getSnapshot();
        assertTrue(f2.jumpPressed());
        assertFalse(f2.jumpJustPressed());
        assertFalse(f2.cameraResetJustPressed());
        assertFalse(f2.toggleMapJustPressed());
        assertFalse(f2.toggleEquipDebugJustPressed());

        // Frame 3: buttons released
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox Controller", 0f, 0f, 0f, 0f, -1f, -1f, false, false, false, false)
        );
        service.update();
        GamepadSnapshot f3 = service.getSnapshot();
        assertFalse(f3.jumpPressed());
        assertFalse(f3.jumpJustPressed());

        // Frame 4: jump pressed again -> rising edge fires cleanly
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox Controller", 0f, 0f, 0f, 0f, -1f, -1f, true, false, false, false)
        );
        service.update();
        GamepadSnapshot f4 = service.getSnapshot();
        assertTrue(f4.jumpPressed());
        assertTrue(f4.jumpJustPressed());
    }

    @Test
    @DisplayName("Linux evdev/xpad untouched 0.0f trigger stays 0.0f until moved, then normalizes normally")
    void triggerActivationStateMachineAcrossFrames() {
        GamepadBackend backend = mock(GamepadBackend.class);
        GamepadInputService service = new GamepadInputService(backend);

        // Frames 1-2: both triggers untouched at 0.0f -> must output 0.0f (not 0.5f)
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox 360 Pad", 0f, 0f, 0f, 0f, 0.0f, 0.0f, false, false, false, false)
        );
        service.start();
        assertEquals(0.0f, service.getSnapshot().leftTrigger(), 1e-6f);
        assertEquals(0.0f, service.getSnapshot().rightTrigger(), 1e-6f);

        service.update();
        assertEquals(0.0f, service.getSnapshot().leftTrigger(), 1e-6f);
        assertEquals(0.0f, service.getSnapshot().rightTrigger(), 1e-6f);

        // Frame 3: left trigger touched (driver begins reporting -1.0f), right still untouched at 0.0f
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox 360 Pad", 0f, 0f, 0f, 0f, -1.0f, 0.0f, false, false, false, false)
        );
        service.update();
        assertEquals(0.0f, service.getSnapshot().leftTrigger(), 1e-6f);
        assertEquals(0.0f, service.getSnapshot().rightTrigger(), 1e-6f);

        // Frame 4: left trigger half-pulled (0.0f) now reads ~0.47; right trigger still untouched (0.0f)
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "Xbox 360 Pad", 0f, 0f, 0f, 0f, 0.0f, 0.0f, false, false, false, false)
        );
        service.update();
        assertTrue(service.getSnapshot().leftTrigger() > 0.40f);
        assertEquals(0.0f, service.getSnapshot().rightTrigger(), 1e-6f);
    }

    @Test
    @DisplayName("Disconnect and reconnect records hot-plug events and resets trigger and edge state")
    void disconnectAndReconnectResetsStateAndLogsHotPlugEvents() {
        GamepadBackend backend = mock(GamepadBackend.class);
        GamepadInputService service = new GamepadInputService(backend);

        // Connect with jump held and activated triggers
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "DualSense", 0f, 0f, 0f, 0f, -1.0f, -1.0f, true, false, false, false)
        );
        service.start();
        assertTrue(service.getSnapshot().connected());
        List<String> connectEvents = service.drainHotPlugEvents();
        assertEquals(1, connectEvents.size());
        assertTrue(connectEvents.get(0).contains("connected"));
        assertTrue(connectEvents.get(0).contains("DualSense"));

        // Unplug controller
        when(backend.poll(anyInt())).thenReturn(null);
        service.update();
        assertEquals(GamepadSnapshot.DISCONNECTED, service.getSnapshot());
        List<String> disconnectEvents = service.drainHotPlugEvents();
        assertEquals(1, disconnectEvents.size());
        assertTrue(disconnectEvents.get(0).contains("disconnected"));
        assertTrue(service.getLastConnectionEvent().contains("disconnected"));

        // Reconnect: triggers start untouched at 0.0f again and jump rising edge re-fires
        when(backend.poll(anyInt())).thenReturn(
                sample(0, "DualSense", 0f, 0f, 0f, 0f, 0.0f, 0.0f, true, false, false, false)
        );
        service.update();
        GamepadSnapshot reconnected = service.getSnapshot();
        assertTrue(reconnected.connected());
        assertTrue(reconnected.jumpJustPressed());
        assertEquals(0.0f, reconnected.leftTrigger(), 1e-6f);

        // Stop resets snapshot cleanly
        service.stop();
        assertEquals(GamepadSnapshot.DISCONNECTED, service.getSnapshot());
    }
}

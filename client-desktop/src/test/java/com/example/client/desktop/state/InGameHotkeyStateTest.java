package com.example.client.desktop.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InGameHotkeyStateTest {

    @Test
    void firstPersonToggleFiresOnRisingEdgeOnlyAndResetsCleanly() {
        InGameHotkeyState hotkeys = new InGameHotkeyState();

        assertFalse(hotkeys.updateFirstPersonToggle(false));
        assertTrue(hotkeys.updateFirstPersonToggle(true));
        assertFalse(hotkeys.updateFirstPersonToggle(true));
        assertFalse(hotkeys.updateFirstPersonToggle(false));
        assertTrue(hotkeys.updateFirstPersonToggle(true));

        hotkeys.reset();
        assertTrue(hotkeys.updateFirstPersonToggle(true));
    }
}

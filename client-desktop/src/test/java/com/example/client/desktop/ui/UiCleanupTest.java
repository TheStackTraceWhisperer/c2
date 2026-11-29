package com.example.client.desktop.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UiCleanupTest {

    @Test
    @DisplayName("DebugLogPanel caps ring buffer at 500 entries and evicts oldest lines")
    void testDebugLogPanelCapsAt500() {
        DebugLogPanel panel = new DebugLogPanel();
        for (int i = 0; i < 625; i++) {
            panel.log("msg-" + i);
        }

        List<String> lines = panel.getLinesSnapshot();
        assertEquals(500, lines.size());
        assertTrue(lines.get(0).endsWith("msg-125"));
        assertTrue(lines.get(499).endsWith("msg-624"));
    }
}

package com.example.client.desktop.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderDebugPanelTest {

    @Test
    void visibilityTogglesAndRecordingRespectPauseAndReset() {
        RenderDebugPanel panel = new RenderDebugPanel();
        assertTrue(panel.isVisible());
        panel.toggle();
        assertFalse(panel.isVisible());
        panel.setVisible(true);
        assertTrue(panel.isVisible());

        panel.recordFrame(0.016f);
        panel.recordRenderStages(0.4f, 2.1f);
        assertEquals(1, panel.getStats().sampleCount());
        assertEquals(16.0f, panel.getStats().currentMs(), 1e-3f);
        assertEquals(2.1f, panel.getStats().lastSceneRenderMs(), 1e-3f);

        panel.togglePaused();
        assertTrue(panel.isPaused());
        panel.recordFrame(0.050f);
        panel.recordRenderStages(9.0f, 9.0f);
        assertEquals(1, panel.getStats().sampleCount());
        assertEquals(16.0f, panel.getStats().currentMs(), 1e-3f);
        assertEquals(2.1f, panel.getStats().lastSceneRenderMs(), 1e-3f);

        panel.setPaused(false);
        panel.recordFrame(0.020f);
        assertEquals(2, panel.getStats().sampleCount());
        assertEquals(20.0f, panel.getStats().currentMs(), 1e-3f);

        panel.reset();
        assertEquals(0, panel.getStats().sampleCount());
    }
}

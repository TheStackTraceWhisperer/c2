package com.example.client.desktop.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FrameTimeHistoryTest {

    @Test
    void emptyHistoryReturnsDefaultScaleAndZeroMetrics() {
        FrameTimeHistory history = new FrameTimeHistory(4);
        FrameTimeHistory.Stats stats = history.computeStats();

        assertEquals(0, stats.sampleCount());
        assertEquals(0.0f, stats.avgMs(), 1e-6f);
        assertEquals(0.0f, stats.avgFps(), 1e-6f);
        assertEquals(33.3f, stats.plotScaleMaxMs(), 1e-4f);

        float[] dest = new float[]{9.0f, 9.0f, 9.0f, 9.0f};
        history.copyOrderedSamples(dest);
        assertArrayEquals(new float[]{0.0f, 0.0f, 0.0f, 0.0f}, dest, 1e-6f);
    }

    @Test
    void recordsAndWrapsRingBufferInChronologicalRightAlignedOrder() {
        FrameTimeHistory history = new FrameTimeHistory(4);
        history.recordFrame(0.0f);
        history.recordFrame(-0.01f);
        history.recordFrame(Float.NaN);
        history.recordFrame(0.010f);
        history.recordFrame(0.020f);

        float[] beforeWrap = new float[4];
        history.copyOrderedSamples(beforeWrap);
        assertArrayEquals(new float[]{0.0f, 0.0f, 10.0f, 20.0f}, beforeWrap, 1e-4f);

        history.recordFrame(0.015f);
        history.recordFrame(0.025f);
        history.recordFrame(0.042f);

        float[] afterWrap = new float[4];
        history.copyOrderedSamples(afterWrap);
        assertArrayEquals(new float[]{20.0f, 15.0f, 25.0f, 42.0f}, afterWrap, 1e-4f);

        FrameTimeHistory.Stats stats = history.computeStats();
        assertEquals(4, stats.sampleCount());
        assertEquals(42.0f, stats.currentMs(), 1e-4f);
        assertEquals(15.0f, stats.minMs(), 1e-4f);
        assertEquals(42.0f, stats.maxMs(), 1e-4f);
        assertEquals(25.5f, stats.avgMs(), 1e-4f);
        assertEquals(42.0f, stats.p99Ms(), 1e-4f);
        assertEquals(1000.0f / 25.5f, stats.avgFps(), 1e-3f);
        assertEquals(1000.0f / 42.0f, stats.onePercentLowFps(), 1e-3f);
        assertEquals(45.0f, stats.plotScaleMaxMs(), 1e-4f);
    }

    @Test
    void sanitizesStageTimingsAndResetsCleanly() {
        FrameTimeHistory history = new FrameTimeHistory(4);
        history.recordFrame(0.016f);
        history.recordStageTimings(1.25f, 3.5f);
        assertEquals(1.25f, history.computeStats().lastSceneUpdateMs(), 1e-4f);
        assertEquals(3.5f, history.computeStats().lastSceneRenderMs(), 1e-4f);

        history.recordStageTimings(-2.0f, Float.POSITIVE_INFINITY);
        assertEquals(0.0f, history.computeStats().lastSceneUpdateMs(), 1e-6f);
        assertEquals(0.0f, history.computeStats().lastSceneRenderMs(), 1e-6f);

        history.reset();
        FrameTimeHistory.Stats cleared = history.computeStats();
        assertEquals(0, cleared.sampleCount());
        assertEquals(0.0f, cleared.currentMs(), 1e-6f);
        assertEquals(0.0f, cleared.lastSceneRenderMs(), 1e-6f);
    }
}

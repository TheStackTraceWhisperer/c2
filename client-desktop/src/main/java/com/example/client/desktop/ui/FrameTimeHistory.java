package com.example.client.desktop.ui;

import java.util.Arrays;

/**
 * Fixed-capacity ring buffer tracking frame times (ms) and CPU stage timings for
 * {@link RenderDebugPanel}.
 */
public final class FrameTimeHistory {

    public static final int DEFAULT_CAPACITY = 180;
    private static final float DEFAULT_PLOT_SCALE_MS = 33.3f;

    public record Stats(
            float currentMs,
            float avgMs,
            float minMs,
            float maxMs,
            float p99Ms,
            float avgFps,
            float onePercentLowFps,
            float plotScaleMaxMs,
            float lastSceneUpdateMs,
            float lastSceneRenderMs,
            int sampleCount
    ) {
    }

    private final float[] ringMs;
    private final float[] sortScratch;
    private int writeIndex;
    private int count;
    private float lastMs;
    private float lastSceneUpdateMs;
    private float lastSceneRenderMs;

    public FrameTimeHistory() {
        this(DEFAULT_CAPACITY);
    }

    public FrameTimeHistory(int capacity) {
        int cap = Math.max(1, capacity);
        this.ringMs = new float[cap];
        this.sortScratch = new float[cap];
    }

    public int capacity() {
        return ringMs.length;
    }

    public void recordFrame(float dtSeconds) {
        if (!Float.isFinite(dtSeconds) || dtSeconds <= 0.0f) {
            return;
        }
        float ms = dtSeconds * 1000.0f;
        ringMs[writeIndex] = ms;
        writeIndex = (writeIndex + 1) % ringMs.length;
        if (count < ringMs.length) {
            count++;
        }
        lastMs = ms;
    }

    public void recordStageTimings(float sceneUpdateMs, float sceneRenderMs) {
        this.lastSceneUpdateMs = sanitizeMs(sceneUpdateMs);
        this.lastSceneRenderMs = sanitizeMs(sceneRenderMs);
    }

    public void reset() {
        Arrays.fill(ringMs, 0.0f);
        writeIndex = 0;
        count = 0;
        lastMs = 0.0f;
        lastSceneUpdateMs = 0.0f;
        lastSceneRenderMs = 0.0f;
    }

    /**
     * Copies stored frame times in chronological order aligned to the right edge of {@code dest}
     * (zero-padding leading slots until {@code dest.length} samples exist).
     */
    public void copyOrderedSamples(float[] dest) {
        if (dest == null || dest.length == 0) {
            return;
        }
        Arrays.fill(dest, 0.0f);
        if (count == 0) {
            return;
        }
        int copyCount = Math.min(count, dest.length);
        int cap = ringMs.length;
        int start = (writeIndex - copyCount + cap) % cap;
        int destOffset = dest.length - copyCount;
        if (start + copyCount <= cap) {
            System.arraycopy(ringMs, start, dest, destOffset, copyCount);
            return;
        }
        int firstPart = cap - start;
        System.arraycopy(ringMs, start, dest, destOffset, firstPart);
        System.arraycopy(ringMs, 0, dest, destOffset + firstPart, copyCount - firstPart);
    }

    public Stats computeStats() {
        if (count == 0) {
            return new Stats(
                    0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, DEFAULT_PLOT_SCALE_MS,
                    lastSceneUpdateMs, lastSceneRenderMs, 0
            );
        }
        float sum = 0.0f;
        float minMs = Float.POSITIVE_INFINITY;
        float maxMs = 0.0f;
        for (int i = 0; i < count; i++) {
            float v = ringMs[i];
            sum += v;
            if (v < minMs) {
                minMs = v;
            }
            if (v > maxMs) {
                maxMs = v;
            }
        }
        float avgMs = sum / count;
        System.arraycopy(ringMs, 0, sortScratch, 0, count);
        Arrays.sort(sortScratch, 0, count);
        int p99Index = Math.min(count - 1, Math.max(0, (int) Math.ceil(count * 0.99) - 1));
        float p99Ms = sortScratch[p99Index];
        float avgFps = avgMs > 1.0e-4f ? 1000.0f / avgMs : 0.0f;
        float onePercentLowFps = p99Ms > 1.0e-4f ? 1000.0f / p99Ms : 0.0f;
        float plotScaleMaxMs = Math.max(DEFAULT_PLOT_SCALE_MS, (float) Math.ceil(maxMs / 5.0f) * 5.0f);
        return new Stats(
                lastMs, avgMs, minMs, maxMs, p99Ms,
                avgFps, onePercentLowFps, plotScaleMaxMs,
                lastSceneUpdateMs, lastSceneRenderMs, count
        );
    }

    private static float sanitizeMs(float ms) {
        return (Float.isFinite(ms) && ms >= 0.0f) ? ms : 0.0f;
    }
}

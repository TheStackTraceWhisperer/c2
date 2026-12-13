package com.example.client.desktop.ui;

import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImBoolean;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * Toggleable ImGui render telemetry window ({@code [F6]}) showing live FPS, 1% low FPS,
 * rolling frame-time graph, CPU stage timings, and zone chunk/actor counts.
 */
public final class RenderDebugPanel {

    private final FrameTimeHistory history = new FrameTimeHistory();
    private final float[] plotBuffer = new float[FrameTimeHistory.DEFAULT_CAPACITY];
    private final ImBoolean vsyncWrapper = new ImBoolean(true);

    private boolean visible = true;
    private boolean paused = false;

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public void toggle() {
        this.visible = !this.visible;
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public void togglePaused() {
        this.paused = !this.paused;
    }

    public void reset() {
        history.reset();
    }

    public void recordFrame(float dtSeconds) {
        if (!paused) {
            history.recordFrame(dtSeconds);
        }
    }

    public void recordRenderStages(float sceneUpdateMs, float sceneRenderMs) {
        if (!paused) {
            history.recordStageTimings(sceneUpdateMs, sceneRenderMs);
        }
    }

    public FrameTimeHistory.Stats getStats() {
        return history.computeStats();
    }

    public void render(int drawnChunks, int culledChunks, int actorCount) {
        render(drawnChunks, culledChunks, actorCount, null, null);
    }

    public void render(
            int drawnChunks,
            int culledChunks,
            int actorCount,
            Boolean vsyncEnabled,
            Consumer<Boolean> onVsyncToggle
    ) {
        if (!visible) {
            return;
        }
        ImGui.setNextWindowPos(410, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(350, 245, ImGuiCond.Once);

        ImBoolean openFlag = new ImBoolean(visible);
        if (!ImGui.begin("Render & Frame Timing [F6]###RenderDebugPanel", openFlag)) {
            visible = openFlag.get();
            ImGui.end();
            return;
        }
        visible = openFlag.get();

        FrameTimeHistory.Stats stats = history.computeStats();
        history.copyOrderedSamples(plotBuffer);

        drawFpsAndFrameMetrics(stats);
        String overlay = String.format(Locale.ROOT, "%.2f ms (max %.1f ms)", stats.currentMs(), stats.maxMs());
        float plotWidth = Math.max(120.0f, ImGui.getContentRegionAvailX());
        ImGui.plotLines("##frametime", plotBuffer, plotBuffer.length, 0, overlay,
                0.0f, stats.plotScaleMaxMs(), plotWidth, 80.0f);
        drawStageAndSceneStats(stats, drawnChunks, culledChunks, actorCount);
        drawControls(vsyncEnabled, onVsyncToggle);

        ImGui.end();
    }

    private static void drawFpsAndFrameMetrics(FrameTimeHistory.Stats stats) {
        String headline = String.format(Locale.ROOT, "FPS: %.1f  (1%% low: %.1f)",
                stats.avgFps(), stats.onePercentLowFps());
        if (stats.sampleCount() == 0) {
            ImGui.textColored(0.75f, 0.75f, 0.80f, 1.0f, headline);
        } else if (stats.avgMs() <= 17.5f) {
            ImGui.textColored(0.25f, 0.92f, 0.45f, 1.0f, headline);
        } else if (stats.avgMs() <= 34.0f) {
            ImGui.textColored(0.95f, 0.82f, 0.25f, 1.0f, headline);
        } else {
            ImGui.textColored(1.0f, 0.35f, 0.35f, 1.0f, headline);
        }
        ImGui.text(String.format(Locale.ROOT, "Frame: %.2f ms  |  Avg: %.2f ms",
                stats.currentMs(), stats.avgMs()));
        ImGui.text(String.format(Locale.ROOT, "Min: %.2f ms  |  Max: %.2f ms  |  P99: %.2f ms",
                stats.minMs(), stats.maxMs(), stats.p99Ms()));
    }

    private static void drawStageAndSceneStats(
            FrameTimeHistory.Stats stats,
            int drawnChunks,
            int culledChunks,
            int actorCount
    ) {
        ImGui.text(String.format(Locale.ROOT, "Scene Update: %.2f ms  |  3D Render: %.2f ms",
                stats.lastSceneUpdateMs(), stats.lastSceneRenderMs()));
        ImGui.text(String.format(Locale.ROOT, "Chunks: %d drawn / %d culled  |  Actors: %d",
                drawnChunks, culledChunks, actorCount));
    }

    private void drawControls(Boolean vsyncEnabled, Consumer<Boolean> onVsyncToggle) {
        if (ImGui.button(paused ? "Resume" : "Pause")) {
            togglePaused();
        }
        ImGui.sameLine();
        if (ImGui.button("Reset")) {
            reset();
        }
        if (vsyncEnabled != null && onVsyncToggle != null) {
            ImGui.sameLine();
            vsyncWrapper.set(vsyncEnabled);
            if (ImGui.checkbox("VSync", vsyncWrapper)) {
                onVsyncToggle.accept(vsyncWrapper.get());
            }
        }
    }
}

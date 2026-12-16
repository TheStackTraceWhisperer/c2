package catalyst.client.desktop.state;

import catalyst.sim.volume.ZoneInteraction;
import catalyst.client.engine.scene.SceneActor;
import catalyst.client.engine.scene.WorldScene;
import catalyst.client.sdk.state.ClientState;
import catalyst.domain.time.VanadielTime;
import catalyst.domain.time.WeatherType;
import catalyst.client.engine.render.FontMojiGlRenderer;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImInt;
import lombok.Getter;
import lombok.Setter;

import java.util.Arrays;

/**
 * Renders the in-game Vana'diel environment HUD banner (diurnal time, weather override, active zoneline alert),
 * timed fade-out HUD alert banners, and 3D-projected floating actor nameplates.
 * Extracted from {@link InGameState} to keep state lifecycle orchestration cohesive.
 */
@Getter
@Setter
public final class InGameHudOverlay {

    private static final float DEFAULT_ALERT_DURATION_SECONDS = 4.0f;
    private static final float ALERT_FADE_OUT_WINDOW_SECONDS = 1.0f;

    private WeatherType currentWeather = WeatherType.CLEAR;
    private boolean manualTimeOverride = false;
    private float manualTimeHour = 12.0f;

    private String activeAlertMessage = null;
    private boolean activeAlertError = false;
    private float activeAlertRemainingSeconds = 0.0f;

    public VanadielTime resolveCurrentTime() {
        return manualTimeOverride ? VanadielTime.ofHour(manualTimeHour) : VanadielTime.now();
    }

    public void showAlert(String message, boolean error) {
        showAlert(message, error, DEFAULT_ALERT_DURATION_SECONDS);
    }

    public void showAlert(String message, boolean error, float durationSeconds) {
        if (message == null || message.isBlank()) {
            clearAlert();
            return;
        }
        this.activeAlertMessage = message;
        this.activeAlertError = error;
        this.activeAlertRemainingSeconds = Math.max(0.5f, durationSeconds);
    }

    public void clearAlert() {
        this.activeAlertMessage = null;
        this.activeAlertError = false;
        this.activeAlertRemainingSeconds = 0.0f;
    }

    public void updateAlerts(float dt) {
        if (activeAlertRemainingSeconds <= 0.0f || activeAlertMessage == null) {
            return;
        }
        activeAlertRemainingSeconds -= Math.max(0.0f, dt);
        if (activeAlertRemainingSeconds <= 0.0f) {
            clearAlert();
        }
    }

    public boolean hasActiveAlert() {
        return activeAlertMessage != null && activeAlertRemainingSeconds > 0.0f;
    }

    public float getActiveAlertAlpha() {
        if (!hasActiveAlert()) {
            return 0.0f;
        }
        if (activeAlertRemainingSeconds >= ALERT_FADE_OUT_WINDOW_SECONDS) {
            return 1.0f;
        }
        return Math.clamp(activeAlertRemainingSeconds / ALERT_FADE_OUT_WINDOW_SECONDS, 0.0f, 1.0f);
    }

    public void renderAlertBanner(int viewportWidth, int viewportHeight) {
        if (!hasActiveAlert()) {
            return;
        }
        float alpha = getActiveAlertAlpha();
        if (alpha <= 0.01f) {
            return;
        }

        int flags = ImGuiWindowFlags.NoDecoration
                | ImGuiWindowFlags.NoInputs
                | ImGuiWindowFlags.AlwaysAutoResize
                | ImGuiWindowFlags.NoSavedSettings
                | ImGuiWindowFlags.NoFocusOnAppearing
                | ImGuiWindowFlags.NoNav;

        ImGui.setNextWindowPos(viewportWidth * 0.5f, 92.0f, ImGuiCond.Always, 0.5f, 0.0f);
        ImGui.setNextWindowBgAlpha(0.82f * alpha);

        if (activeAlertError) {
            ImGui.pushStyleColor(ImGuiCol.WindowBg, 0.30f, 0.06f, 0.06f, 0.85f * alpha);
            ImGui.pushStyleColor(ImGuiCol.Border, 0.95f, 0.35f, 0.30f, alpha);
        } else {
            ImGui.pushStyleColor(ImGuiCol.WindowBg, 0.06f, 0.16f, 0.28f, 0.85f * alpha);
            ImGui.pushStyleColor(ImGuiCol.Border, 0.35f, 0.82f, 1.00f, alpha);
        }
        try {
            if (ImGui.begin("##hud_alert_banner", flags)) {
                if (activeAlertError) {
                    ImGui.textColored(1.0f, 0.55f, 0.50f, alpha, activeAlertMessage);
                } else {
                    ImGui.textColored(0.55f, 0.92f, 1.0f, alpha, activeAlertMessage);
                }
            }
            ImGui.end();
        } finally {
            ImGui.popStyleColor(2);
        }
    }

    public static String formatZonelineDestination(ZoneInteraction activeZoneline) {
        return InGameNameplateRenderer.formatZonelineDestination(activeZoneline);
    }

    public void renderClockBanner(VanadielTime vTime, ZoneInteraction activeZoneline) {
        float bannerX = Math.max(390.0f, (ImGui.getIO().getDisplaySizeX() - 520.0f) * 0.5f);
        ImGui.setNextWindowPos(bannerX, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(520, 0, ImGuiCond.Once);
        ImGui.begin("Vana'diel Environment");
        ImGui.textColored(1.0f, 0.85f, 0.35f, 1.0f, vTime.formatClockSummary());
        ImGui.sameLine();
        ImGui.textColored(0.4f, 0.85f, 1.0f, 1.0f, " | Weather: " + currentWeather.getDisplayName());

        String[] weatherNames = Arrays.stream(WeatherType.values()).map(WeatherType::getDisplayName).toArray(String[]::new);
        ImInt weatherIdx = new ImInt(currentWeather.ordinal());
        if (ImGui.combo("Weather", weatherIdx, weatherNames)) {
            currentWeather = WeatherType.values()[weatherIdx.get()];
        }

        if (ImGui.checkbox("Manual Time Override", manualTimeOverride)) {
            manualTimeOverride = !manualTimeOverride;
        }

        if (manualTimeOverride) {
            float[] hourArr = new float[]{manualTimeHour};
            if (ImGui.sliderFloat("Time of Day", hourArr, 0.0f, 24.0f, "%.1f h")) {
                manualTimeHour = hourArr[0];
            }
            if (ImGui.button("Dawn (05:00)")) manualTimeHour = 5.0f;
            ImGui.sameLine();
            if (ImGui.button("Noon (12:00)")) manualTimeHour = 12.0f;
            ImGui.sameLine();
            if (ImGui.button("Dusk (18:00)")) manualTimeHour = 18.0f;
            ImGui.sameLine();
            if (ImGui.button("Midnight (00:00)")) manualTimeHour = 0.0f;
        }

        if (activeZoneline != null) {
            ImGui.separator();
            ImGui.textColored(0.2f, 1.0f, 0.4f, 1.0f,
                    ">>> [ZONELINE] Gate to " + formatZonelineDestination(activeZoneline) + " (Walk across to change zone) <<<");
        }
        ImGui.end();
    }

    public void renderNameplates(
            ClientState clientState,
            String localCharacterName,
            float[] proj,
            float[] view,
            int fbWidth,
            int fbHeight,
            long now
    ) {
        renderNameplates(clientState, localCharacterName, proj, view, fbWidth, fbHeight, now, null, null, null);
    }

    public void renderNameplates(
            ClientState clientState,
            String localCharacterName,
            float[] proj,
            float[] view,
            int fbWidth,
            int fbHeight,
            long now,
            WorldScene worldScene,
            FontMojiGlRenderer fontMojiGlRenderer,
            ZoneInteraction activeZoneline
    ) {
        InGameNameplateRenderer.renderNameplates(
                clientState, localCharacterName, proj, view, fbWidth, fbHeight,
                now, worldScene, fontMojiGlRenderer, activeZoneline);
    }

    static float resolveActorNameplateOffsetY(SceneActor actor, float fallbackHeight) {
        return InGameNameplateRenderer.resolveActorNameplateOffsetY(actor, fallbackHeight);
    }

    public static void drawBillboardLabel(float screenX, float screenY, String windowId, String text, float r, float g, float b) {
        InGameNameplateRenderer.drawBillboardLabel(screenX, screenY, windowId, text, r, g, b);
    }
}

package catalyst.client.desktop.ui.radar;

import catalyst.client.engine.camera.SceneCamera;
import catalyst.client.engine.world.ZoneNameRegistry;
import catalyst.client.sdk.state.ClientState;
import imgui.ImColor;
import imgui.ImDrawList;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImBoolean;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Prototype
@RequiredArgsConstructor
public class WorldRadarPanel {

    @Getter private final RadarViewportConfig config;
    private final ClientState clientState;
    private final SceneCamera camera;

    private final ImBoolean showGridWrapper = new ImBoolean(true);
    private final ImBoolean showAoiWrapper = new ImBoolean(true);
    private final ImBoolean showNamesWrapper = new ImBoolean(true);

    public static float[] worldToScreen(float worldX, float worldZ, float localX, float localZ,
                                         float centerX, float centerY, float pixelsPerMeter) {
        float dx = worldX - localX;
        float dz = worldZ - localZ;
        float screenX = centerX + (dx * pixelsPerMeter);
        float screenY = centerY - (dz * pixelsPerMeter); // +Z is North (screen up)
        return new float[]{screenX, screenY};
    }

    public void render() {
        ImGui.setNextWindowPos(390, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(520, 680, ImGuiCond.Once);
        ImGui.begin("World Radar");

        renderTelemetryHeader();
        ImGui.separator();

        renderViewportControls();
        ImGui.separator();

        handleMouseWheelZoom();
        renderRadarCanvas();

        ImGui.end();
    }

    private void renderTelemetryHeader() {
        int zoneId = clientState.getCurrentZoneId();
        String zoneName = ZoneNameRegistry.getZoneName(zoneId);
        int worldId = clientState.getCurrentWorldId() > 0 ? clientState.getCurrentWorldId() : 1;
        int nearbyCount = clientState.getRemoteEntities().size();

        ImGui.text(String.format("Zone: %s (ID: %d)  |  World: %d  |  Nearby Players: %d",
                zoneName, zoneId, worldId, nearbyCount));

        // Calculate 50m region cell bounds in world coordinates
        int regionX0 = (int) (Math.floor(clientState.getX() / 50.0) * 50);
        int regionX1 = regionX0 + 50;
        int regionZ0 = (int) (Math.floor(clientState.getZ() / 50.0) * 50);
        int regionZ1 = regionZ0 + 50;

        ImGui.text(String.format("Pos: X: %.2f  Y: %.2f  Z: %.2f  |  Region: [X: %d..%d, Z: %d..%d]",
                clientState.getX(), clientState.getY(), clientState.getZ(), regionX0, regionX1, regionZ0, regionZ1));

        ImGui.text(String.format("Facing: %.1f°  |  Cam: %.1f°  |  Radius: %.0fm (PageUp/Down to zoom)",
                clientState.getYaw(), camera.getYaw(), config.getRadarRadiusMeters()));
    }

    private void renderViewportControls() {
        if (ImGui.button(" - ")) {
            config.zoomOut();
        }
        ImGui.sameLine();
        if (ImGui.button(" + ")) {
            config.zoomIn();
        }
        ImGui.sameLine();
        ImGui.text(String.format("Radius: %.0fm", config.getRadarRadiusMeters()));

        ImGui.sameLine();
        if (ImGui.button("Reset Cam")) {
            camera.reset();
        }

        ImGui.sameLine();
        showGridWrapper.set(config.isShowGrid());
        if (ImGui.checkbox("Grid", showGridWrapper)) {
            config.setShowGrid(showGridWrapper.get());
        }

        ImGui.sameLine();
        showAoiWrapper.set(config.isShowAoiCircle());
        if (ImGui.checkbox("AoI (50m)", showAoiWrapper)) {
            config.setShowAoiCircle(showAoiWrapper.get());
        }

        ImGui.sameLine();
        showNamesWrapper.set(config.isShowNameplates());
        if (ImGui.checkbox("Names", showNamesWrapper)) {
            config.setShowNameplates(showNamesWrapper.get());
        }
    }

    private void handleMouseWheelZoom() {
        float mouseWheel = ImGui.getIO().getMouseWheel();
        if (mouseWheel != 0.0f && ImGui.isWindowHovered()) {
            config.zoomSmooth(-mouseWheel * 10.0f);
        }
    }

    private void renderRadarCanvas() {
        ImDrawList drawList = ImGui.getWindowDrawList();
        float canvasX0 = ImGui.getCursorScreenPosX();
        float canvasY0 = ImGui.getCursorScreenPosY();
        float canvasW = ImGui.getContentRegionAvailX();
        float canvasH = ImGui.getContentRegionAvailY();
        float canvasSize = Math.max(100.0f, Math.min(canvasW, canvasH));
        float centerX = canvasX0 + canvasW / 2.0f;
        float centerY = canvasY0 + canvasSize / 2.0f;
        float radarRadiusPixels = (canvasSize / 2.0f) - 8.0f;

        ImGui.dummy(canvasW, canvasSize);

        if (radarRadiusPixels <= 10.0f) {
            return;
        }

        float radarRadiusMeters = config.getRadarRadiusMeters();
        float pixelsPerMeter = radarRadiusPixels / radarRadiusMeters;
        float localX = clientState.getX();
        float localZ = clientState.getZ();

        WorldRadarLayerRenderer.drawBackgroundAndGrid(
                drawList, config, centerX, centerY, radarRadiusPixels, pixelsPerMeter, radarRadiusMeters, localX, localZ);
        drawCompassAndLegend(drawList, centerX, centerY, radarRadiusPixels, pixelsPerMeter, radarRadiusMeters);
        drawAoiCircle(drawList, centerX, centerY, pixelsPerMeter, radarRadiusMeters);
        drawLocalPlayerAndFov(drawList, centerX, centerY, radarRadiusPixels);
        WorldRadarLayerRenderer.drawRemoteEntities(
                drawList, clientState, config, centerX, centerY, radarRadiusPixels, pixelsPerMeter, localX, localZ);
    }

    private void drawCompassAndLegend(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float pixelsPerMeter,
            float radarRadiusMeters
    ) {
        int colRimTick = ImColor.rgba(148, 163, 184, 160);
        drawList.addLine(centerX, centerY - radarRadiusPixels, centerX, centerY - radarRadiusPixels + 8.0f, colRimTick, 1.5f);
        drawList.addLine(centerX, centerY + radarRadiusPixels - 8.0f, centerX, centerY + radarRadiusPixels, colRimTick, 1.5f);
        drawList.addLine(centerX + radarRadiusPixels - 8.0f, centerY, centerX + radarRadiusPixels, centerY, colRimTick, 1.5f);
        drawList.addLine(centerX - radarRadiusPixels, centerY, centerX - radarRadiusPixels + 8.0f, centerY, colRimTick, 1.5f);

        int colCardinalText = ImColor.rgba(148, 163, 184, 220);
        drawList.addText(centerX - 4.0f, centerY - radarRadiusPixels + 10.0f, colCardinalText, "N");
        drawList.addText(centerX - 4.0f, centerY + radarRadiusPixels - 22.0f, colCardinalText, "S");
        drawList.addText(centerX + radarRadiusPixels - 18.0f, centerY - 7.0f, colCardinalText, "E");
        drawList.addText(centerX - radarRadiusPixels + 10.0f, centerY - 7.0f, colCardinalText, "W");

        int colRing = ImColor.rgba(56, 68, 94, 112);
        int colRingText = ImColor.rgba(148, 163, 184, 160);
        for (float r : RadarViewportConfig.ZOOM_LEVELS) {
            if (r < radarRadiusMeters) {
                float ringPixels = r * pixelsPerMeter;
                drawList.addCircle(centerX, centerY, ringPixels, colRing, 48, 1.0f);
                drawList.addText(centerX + 4.0f, centerY - ringPixels + 2.0f, colRingText, (int) r + "m");
            }
        }
    }

    private void drawAoiCircle(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float pixelsPerMeter,
            float radarRadiusMeters
    ) {
        if (config.isShowAoiCircle() && config.getAoiRadiusMeters() <= radarRadiusMeters) {
            float aoiPixels = config.getAoiRadiusMeters() * pixelsPerMeter;
            int colAoi = ImColor.rgba(0, 170, 204, 80);
            drawList.addCircle(centerX, centerY, aoiPixels, colAoi, 48, 1.5f);
        }
    }

    private void drawLocalPlayerAndFov(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float radarRadiusPixels
    ) {
        // SceneCamera View Frustum Cone
        double camRad = Math.toRadians(camera.getYaw());
        double leftRad = Math.toRadians(camera.getYaw() - 25.0);
        double rightRad = Math.toRadians(camera.getYaw() + 25.0);
        float coneLength = Math.min(radarRadiusPixels * 0.45f, 60.0f);

        float camTipX = centerX + (float) (coneLength * Math.sin(camRad));
        float camTipY = centerY - (float) (coneLength * Math.cos(camRad));

        float leftConeX = centerX + (float) (coneLength * Math.sin(leftRad));
        float leftConeY = centerY - (float) (coneLength * Math.cos(leftRad));

        float rightConeX = centerX + (float) (coneLength * Math.sin(rightRad));
        float rightConeY = centerY - (float) (coneLength * Math.cos(rightRad));

        int colFrustumFill = ImColor.rgba(96, 165, 250, 35);
        int colFrustumLine = ImColor.rgba(147, 197, 253, 110);
        int colFrustumCenter = ImColor.rgba(191, 219, 254, 160);

        drawList.addTriangleFilled(centerX, centerY, leftConeX, leftConeY, rightConeX, rightConeY, colFrustumFill);
        drawList.addLine(centerX, centerY, leftConeX, leftConeY, colFrustumLine, 1.2f);
        drawList.addLine(centerX, centerY, rightConeX, rightConeY, colFrustumLine, 1.2f);
        drawList.addLine(leftConeX, leftConeY, rightConeX, rightConeY, colFrustumLine, 1.0f);
        drawList.addLine(centerX, centerY, camTipX, camTipY, colFrustumCenter, 1.5f);

        // Local Player (centered)
        int colLocal = ImColor.rgba(34, 197, 94, 255);
        int colLocalOutline = ImColor.rgba(255, 255, 255, 220);
        drawList.addCircleFilled(centerX, centerY, 6.0f, colLocal, 16);
        drawList.addCircle(centerX, centerY, 6.0f, colLocalOutline, 16, 1.5f);

        // Local Player Heading Indicator (yaw degrees: 0 = North / -Y, 90 = East / +X)
        double yawRad = Math.toRadians(clientState.getYaw());
        float tipX = centerX + (float) (14.0 * Math.sin(yawRad));
        float tipY = centerY - (float) (14.0 * Math.cos(yawRad));
        int colLocalYaw = ImColor.rgba(134, 239, 172, 255);
        drawList.addLine(centerX, centerY, tipX, tipY, colLocalYaw, 2.5f);
    }
}

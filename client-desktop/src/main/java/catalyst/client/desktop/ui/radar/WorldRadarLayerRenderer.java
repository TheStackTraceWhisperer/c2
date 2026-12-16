package catalyst.client.desktop.ui.radar;

import catalyst.client.sdk.state.ClientState;
import catalyst.domain.character.JobId;
import imgui.ImColor;
import imgui.ImDrawList;
import imgui.ImGui;

/**
 * Package-private grid and remote entity rendering helpers for {@link WorldRadarPanel}.
 */
final class WorldRadarLayerRenderer {

    private static final int COL_BG = ImColor.rgba(21, 24, 34, 240);
    private static final int COL_BORDER = ImColor.rgba(69, 80, 101, 255);
    private static final int COL_GRID_MINOR = ImColor.rgba(45, 55, 75, 80);
    private static final int COL_GRID_MAJOR = ImColor.rgba(75, 95, 125, 140);
    private static final int COL_ORIGIN_AXIS = ImColor.rgba(234, 179, 8, 180);
    private static final int COL_COORD_TEXT = ImColor.rgba(148, 163, 184, 180);

    private WorldRadarLayerRenderer() {
    }

    static void drawBackgroundAndGrid(
            ImDrawList drawList,
            RadarViewportConfig config,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float pixelsPerMeter,
            float radarRadiusMeters,
            float localX,
            float localZ
    ) {
        drawList.addCircleFilled(centerX, centerY, radarRadiusPixels, COL_BG, 64);
        drawList.addCircle(centerX, centerY, radarRadiusPixels, COL_BORDER, 64, 2.0f);
        if (!config.isShowGrid()) {
            return;
        }
        float minorStep = (radarRadiusMeters <= 60.0f) ? 10.0f : (radarRadiusMeters <= 120.0f ? 20.0f : 50.0f);
        float majorStep = (radarRadiusMeters <= 60.0f) ? 50.0f : 100.0f;
        drawGridAxis(drawList, centerX, centerY, radarRadiusPixels, pixelsPerMeter,
                radarRadiusMeters, localX, minorStep, majorStep, false);
        drawGridAxis(drawList, centerX, centerY, radarRadiusPixels, pixelsPerMeter,
                radarRadiusMeters, localZ, minorStep, majorStep, true);
        drawOriginMarker(drawList, centerX, centerY, radarRadiusPixels, pixelsPerMeter, localX, localZ);
    }

    private static void drawGridAxis(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float pixelsPerMeter,
            float radarRadiusMeters,
            float localCoord,
            float minorStep,
            float majorStep,
            boolean horizontal
    ) {
        float start = (float) Math.floor((localCoord - radarRadiusMeters) / minorStep) * minorStep;
        float end = (float) Math.ceil((localCoord + radarRadiusMeters) / minorStep) * minorStep;
        int majorMod = Math.round(majorStep / minorStep);

        for (float worldCoord = start; worldCoord <= end; worldCoord += minorStep) {
            float offset = (worldCoord - localCoord) * pixelsPerMeter;
            float delta = horizontal ? -offset : offset;
            if (Math.abs(delta) >= radarRadiusPixels) {
                continue;
            }
            drawSingleGridLine(
                    drawList, centerX, centerY, radarRadiusPixels,
                    worldCoord, delta, minorStep, majorMod, horizontal);
        }
    }

    private static void drawSingleGridLine(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float worldCoord,
            float delta,
            float minorStep,
            int majorMod,
            boolean horizontal
    ) {
        float chord = (float) Math.sqrt(radarRadiusPixels * radarRadiusPixels - delta * delta);
        boolean isOrigin = Math.abs(worldCoord) < 0.01f;
        boolean isMajor = Math.abs(Math.round(worldCoord / minorStep) % majorMod) == 0;
        int col = isOrigin ? COL_ORIGIN_AXIS : (isMajor ? COL_GRID_MAJOR : COL_GRID_MINOR);
        float thickness = isOrigin ? 1.8f : (isMajor ? 1.4f : 1.0f);
        String label = (isMajor && chord > 24.0f) ? (((int) worldCoord) + "m") : null;

        if (horizontal) {
            float lineY = centerY + delta;
            drawList.addLine(centerX - chord, lineY, centerX + chord, lineY, col, thickness);
            if (label != null) {
                drawList.addText(centerX - chord + 4.0f, lineY - 14.0f, COL_COORD_TEXT, label);
            }
            return;
        }
        float lineX = centerX + delta;
        drawList.addLine(lineX, centerY - chord, lineX, centerY + chord, col, thickness);
        if (label != null) {
            drawList.addText(lineX + 3.0f, centerY - chord + 4.0f, COL_COORD_TEXT, label);
        }
    }

    private static void drawOriginMarker(
            ImDrawList drawList,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float pixelsPerMeter,
            float localX,
            float localZ
    ) {
        float originDx = -localX * pixelsPerMeter;
        float originDy = localZ * pixelsPerMeter;
        if (originDx * originDx + originDy * originDy >= radarRadiusPixels * radarRadiusPixels) {
            return;
        }
        float ox = centerX + originDx;
        float oy = centerY + originDy;
        drawList.addCircleFilled(ox, oy, 4.0f, COL_ORIGIN_AXIS, 12);
        drawList.addCircle(ox, oy, 7.0f, COL_ORIGIN_AXIS, 12, 1.2f);
        drawList.addText(ox + 9.0f, oy - 7.0f, COL_ORIGIN_AXIS, "(0,0)");
    }

    static void drawRemoteEntities(
            ImDrawList drawList,
            ClientState clientState,
            RadarViewportConfig config,
            float centerX,
            float centerY,
            float radarRadiusPixels,
            float pixelsPerMeter,
            float localX,
            float localZ
    ) {
        if (clientState.getRemoteEntities().isEmpty()) {
            drawList.addText(centerX - 60.0f, centerY + radarRadiusPixels - 24.0f,
                    ImColor.rgba(148, 163, 184, 160), "No entities in range");
            return;
        }
        float mouseX = ImGui.getMousePosX();
        float mouseY = ImGui.getMousePosY();
        long renderTime = System.currentTimeMillis();

        for (var remote : clientState.getRemoteEntities().values()) {
            drawSingleRemoteEntity(drawList, clientState, config, remote, renderTime,
                    localX, localZ, centerX, centerY, pixelsPerMeter, mouseX, mouseY);
        }
    }

    private static void drawSingleRemoteEntity(
            ImDrawList drawList,
            ClientState clientState,
            RadarViewportConfig config,
            ClientState.RemoteEntityState remote,
            long renderTime,
            float localX,
            float localZ,
            float centerX,
            float centerY,
            float pixelsPerMeter,
            float mouseX,
            float mouseY
    ) {
        var interp = clientState.sampleInterpolatedEntity(remote.characterId(), renderTime);
        float entX = (interp != null) ? interp.x() : remote.x();
        float entZ = (interp != null) ? interp.z() : remote.z();
        float entYaw = (interp != null) ? interp.yaw() : remote.yaw();

        float dist = (float) Math.hypot(entX - localX, entZ - localZ);
        if (dist > config.getRadarRadiusMeters()) {
            return;
        }

        float px = centerX + ((entX - localX) * pixelsPerMeter);
        float py = centerY - ((entZ - localZ) * pixelsPerMeter);
        boolean isNpc = remote.mainJobId() == JobId.NPC;
        int markerCol = isNpc ? ImColor.rgba(245, 199, 56, 255) : ImColor.rgba(56, 189, 248, 255);
        int yawCol = isNpc ? ImColor.rgba(253, 224, 71, 255) : ImColor.rgba(125, 211, 252, 255);

        drawList.addCircleFilled(px, py, isNpc ? 4.5f : 5.0f, markerCol, 16);
        double rRad = Math.toRadians(entYaw);
        drawList.addLine(px, py, px + (float) (9.0 * Math.sin(rRad)), py - (float) (9.0 * Math.cos(rRad)), yawCol, 1.8f);

        if (config.isShowNameplates()) {
            String label = isNpc
                    ? String.format("%s [NPC]", remote.name())
                    : String.format("%s [%s Lv.%d]", remote.name(), JobId.toAbbreviation(remote.mainJobId()), remote.level());
            drawList.addText(px - 25.0f, py - 18.0f, ImColor.rgba(248, 250, 252, 230), label);
        }

        if (Math.hypot(mouseX - px, mouseY - py) <= 8.0f) {
            drawEntityTooltip(remote, isNpc, dist);
        }
    }

    private static void drawEntityTooltip(ClientState.RemoteEntityState remote, boolean isNpc, float dist) {
        ImGui.beginTooltip();
        if (isNpc) {
            ImGui.textColored(0.96f, 0.78f, 0.22f, 1.0f, remote.name() + " [Town NPC]");
            ImGui.text("NPC ID: " + remote.characterId());
        } else {
            ImGui.text(remote.name() + " (Player ID: " + remote.characterId() + ")");
            ImGui.text(JobId.toAbbreviation(remote.mainJobId()) + " Level " + remote.level());
        }
        ImGui.text(String.format("Distance: %.1fm", dist));
        ImGui.text(String.format("Coords: (%.2f, %.2f, %.2f)", remote.x(), remote.y(), remote.z()));
        ImGui.endTooltip();
    }
}

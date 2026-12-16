package catalyst.client.desktop.ui.map;

import catalyst.sim.volume.ZoneInteraction;
import catalyst.client.engine.world.ZoneNameRegistry;
import catalyst.client.sdk.state.ClientState;
import catalyst.domain.character.JobId;
import imgui.ImColor;
import imgui.ImDrawList;
import imgui.ImGui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Package-private cartography overlay marker collector, player-arrow drawer, and tooltip helper.
 */
final class InGameMapMarkerRenderer {

    record MapMarker(
            String name,
            String gridCoord,
            float worldX,
            float worldZ,
            String category,
            int colorRgba
    ) {
    }

    private InGameMapMarkerRenderer() {
    }

    static float[] worldToMapPixel(float worldX, float worldZ, float span, float xOff, float yOff) {
        float mapX = 0.5f + (worldX / span) * 512.0f - xOff;
        float mapY = -0.5f + (-worldZ / span) * 512.0f - yOff;
        return new float[]{mapX, mapY};
    }

    static String formatGridCoord(float mapPxX, float mapPxY) {
        int col = Math.max(0, Math.min(15, (int) Math.floor(15.0f * mapPxX / 512.0f)));
        int row = Math.max(1, Math.min(16, 1 + (int) Math.floor(15.0f * mapPxY / 512.0f)));
        return ((char) ('A' + col)) + "-" + row;
    }

    static int renderMarkersAndPlayer(
            ImDrawList drawList,
            float startX,
            float startY,
            float mapSize,
            float span,
            float xOff,
            float yOff,
            float playerX,
            float playerZ,
            float playerYaw,
            List<ZoneInteraction> zoneInteractions,
            Collection<ClientState.RemoteEntityState> remoteEntities
    ) {
        List<MapMarker> markers = collectMarkers(span, xOff, yOff, zoneInteractions, remoteEntities);
        MapMarker hovered = drawMarkersAndFindHovered(drawList, markers, startX, startY, mapSize, span, xOff, yOff);
        drawPlayerIndicator(drawList, startX, startY, mapSize, span, xOff, yOff, playerX, playerZ, playerYaw);
        drawHoveredTooltip(hovered, playerX, playerZ);
        return markers.size();
    }

    private static List<MapMarker> collectMarkers(
            float span,
            float xOff,
            float yOff,
            List<ZoneInteraction> zoneInteractions,
            Collection<ClientState.RemoteEntityState> remoteEntities
    ) {
        List<MapMarker> markers = new ArrayList<>();
        if (zoneInteractions != null) {
            for (ZoneInteraction zi : zoneInteractions) {
                MapMarker marker = buildInteractionMarker(zi, span, xOff, yOff);
                if (marker != null) {
                    markers.add(marker);
                }
            }
        }
        if (remoteEntities != null) {
            for (ClientState.RemoteEntityState entity : remoteEntities) {
                markers.add(buildRemoteEntityMarker(entity, span, xOff, yOff));
            }
        }
        return markers;
    }

    private static MapMarker buildInteractionMarker(ZoneInteraction zi, float span, float xOff, float yOff) {
        float mx = zi.getPosition().x();
        float mz = zi.getPosition().z();
        float[] px = worldToMapPixel(mx, mz, span, xOff, yOff);
        String grid = formatGridCoord(px[0], px[1]);

        if (zi.isZoneLine()) {
            Integer targetZone = zi.getTargetZoneId();
            String label = (targetZone != null)
                    ? "Zoneline -> " + ZoneNameRegistry.getZoneName(targetZone) + " (#" + targetZone + ")"
                    : (zi.isMogHouse() ? "Mog House Residence" : "Zoneline [" + zi.getDestId() + "]");
            String category = zi.isMogHouse() ? "MOG_HOUSE" : "GATE";
            int color = zi.isMogHouse() ? ImColor.rgba(255, 140, 220, 255) : ImColor.rgba(100, 220, 255, 255);
            return new MapMarker(label, grid, mx, mz, category, color);
        }
        if (zi.isZoneEntrance()) {
            return new MapMarker("Spawn Point [" + zi.getSourceId() + "]", grid, mx, mz,
                    "ENTRANCE", ImColor.rgba(150, 255, 150, 255));
        }
        if (zi.isDoor()) {
            return new MapMarker("Door / Gateway [" + zi.getSourceId() + "]", grid, mx, mz,
                    "DOOR", ImColor.rgba(200, 180, 255, 255));
        }
        if (zi.isFishingArea()) {
            return new MapMarker("Fishing Boundary [" + zi.getSourceId() + "]", grid, mx, mz,
                    "FISHING", ImColor.rgba(130, 200, 255, 255));
        }
        return null;
    }

    private static MapMarker buildRemoteEntityMarker(
            ClientState.RemoteEntityState entity, float span, float xOff, float yOff
    ) {
        float mx = entity.x();
        float mz = entity.z();
        float[] px = worldToMapPixel(mx, mz, span, xOff, yOff);
        String grid = formatGridCoord(px[0], px[1]);

        boolean isNpc = entity.mainJobId() == JobId.NPC;
        String label = isNpc
                ? "[NPC] " + entity.name()
                : entity.name() + " (" + JobId.toAbbreviation(entity.mainJobId()) + " Lv" + entity.level() + ")";
        String cat = isNpc ? "NPC" : "PLAYER";
        int color = isNpc ? ImColor.rgba(255, 190, 70, 255) : ImColor.rgba(80, 255, 120, 255);
        return new MapMarker(label, grid, mx, mz, cat, color);
    }

    private static MapMarker drawMarkersAndFindHovered(
            ImDrawList drawList,
            List<MapMarker> markers,
            float startX,
            float startY,
            float mapSize,
            float span,
            float xOff,
            float yOff
    ) {
        float mouseX = ImGui.getMousePosX();
        float mouseY = ImGui.getMousePosY();
        MapMarker hovered = null;

        for (MapMarker m : markers) {
            float[] lmMapPx = worldToMapPixel(m.worldX(), m.worldZ(), span, xOff, yOff);
            float lmMapX = lmMapPx[0];
            float lmMapY = lmMapPx[1];
            if (lmMapX < -20.0f || lmMapX > 532.0f || lmMapY < -20.0f || lmMapY > 532.0f) {
                continue;
            }
            float lx = startX + Math.clamp(lmMapX / 512.0f, 0.005f, 0.995f) * mapSize;
            float ly = startY + Math.clamp(lmMapY / 512.0f, 0.005f, 0.995f) * mapSize;
            drawList.addCircle(lx, ly, 4.5f, m.colorRgba(), 12, 1.5f);
            drawList.addCircleFilled(lx, ly, 2.0f, ImColor.rgba(255, 255, 255, 255), 8);
            if (Math.hypot(mouseX - lx, mouseY - ly) <= 8.0f) {
                hovered = m;
                drawList.addCircle(lx, ly, 9.0f, ImColor.rgba(255, 255, 255, 220), 16, 2.0f);
            }
        }
        return hovered;
    }

    private static void drawPlayerIndicator(
            ImDrawList drawList,
            float startX,
            float startY,
            float mapSize,
            float span,
            float xOff,
            float yOff,
            float playerX,
            float playerZ,
            float playerYaw
    ) {
        float[] playerPx = worldToMapPixel(playerX, playerZ, span, xOff, yOff);
        float pNormX = playerPx[0] / 512.0f;
        float pNormY = playerPx[1] / 512.0f;
        if (pNormX < 0.0f || pNormX > 1.0f || pNormY < 0.0f || pNormY > 1.0f) {
            return;
        }
        float px = startX + pNormX * mapSize;
        float py = startY + pNormY * mapSize;
        drawList.addCircleFilled(px, py, 7.0f, ImColor.rgba(50, 255, 100, 90));
        drawList.addCircleFilled(px, py, 3.5f, ImColor.rgba(50, 255, 100, 255));
        drawList.addCircle(px, py, 3.5f, ImColor.rgba(255, 255, 255, 255), 10, 1.2f);
        float angleRad = (float) Math.toRadians(playerYaw);
        drawList.addLine(px, py,
                px + (float) Math.sin(angleRad) * 14.0f,
                py - (float) Math.cos(angleRad) * 14.0f,
                ImColor.rgba(255, 255, 255, 240), 2.0f);
    }

    private static void drawHoveredTooltip(MapMarker hoveredMarker, float playerX, float playerZ) {
        if (hoveredMarker == null) {
            return;
        }
        ImGui.beginTooltip();
        ImGui.textColored(1.0f, 0.85f, 0.35f, 1.0f, "[" + hoveredMarker.gridCoord() + "] " + hoveredMarker.name());
        float dist = (float) Math.hypot(hoveredMarker.worldX() - playerX, hoveredMarker.worldZ() - playerZ);
        ImGui.text(String.format("Type: %s | Pos: (%.1f, %.1f) | Range: %.1fm",
                hoveredMarker.category(), hoveredMarker.worldX(), hoveredMarker.worldZ(), dist));
        ImGui.endTooltip();
    }
}

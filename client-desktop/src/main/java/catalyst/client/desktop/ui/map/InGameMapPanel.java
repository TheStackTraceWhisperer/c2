package catalyst.client.desktop.ui.map;

import catalyst.sim.volume.ZoneInteraction;
import catalyst.client.engine.world.ZoneNameRegistry;
import catalyst.client.sdk.state.ClientState;
import catalyst.dat.tables.ZoneMap;
import imgui.ImColor;
import imgui.ImDrawList;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImInt;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;
import lombok.Setter;

import java.util.Collection;
import java.util.List;

/**
 * Authentic live in-game FFXI cartography map overlay.
 * Follows retail FFXI and XIM's MapDrawer architecture:
 * - Dynamic texture loading from ZoneMapTable for any retail zone and sub-zone/floor
 * - Real-time local player positioning with rotating directional heading indicator
 * - 100% dynamic POI pins derived directly from game files:
 *   - Retail ZoneInteraction records (zonelines to other zones, entrances, interactive doors)
 *   - Live remote entities within Area of Interest (AOI) managed by server deltas
 * - Zero hardcoded landmark tables or synthetic coordinates
 * - Toggleable via keybind [M] or UI action
 */
@Prototype
public class InGameMapPanel implements AutoCloseable {

    public record DynamicMapMarker(
            String name,
            String gridCoord,
            float worldX,
            float worldZ,
            String category,
            int colorRgba
    ) {}

    @Getter
    @Setter
    private boolean visible = false;

    private float windowPosX = 260.0f;
    private float windowPosY = 40.0f;

    private final ZoneMapAssetStore assetStore = new ZoneMapAssetStore();

    private int activeZoneId = -1;
    private int activeSubZoneId = 0;

    public void setWindowPosition(float x, float y) {
        this.windowPosX = x;
        this.windowPosY = y;
    }

    public boolean hasLoadedTexture(int zoneId, int subZoneId) {
        return assetStore.hasLoadedTexture(zoneId, subZoneId);
    }

    public void toggle() {
        this.visible = !this.visible;
    }

    public void render(
            int zoneId,
            float playerX,
            float playerY,
            float playerZ,
            float playerYaw,
            List<ZoneInteraction> zoneInteractions,
            Collection<ClientState.RemoteEntityState> remoteEntities
    ) {
        if (this.activeZoneId != zoneId) {
            this.activeSubZoneId = 0;
        }
        render(zoneId, activeSubZoneId, playerX, playerY, playerZ, playerYaw, zoneInteractions, remoteEntities);
    }

    public void render(
            int zoneId,
            int subZoneId,
            float playerX,
            float playerY,
            float playerZ,
            float playerYaw,
            List<ZoneInteraction> zoneInteractions,
            Collection<ClientState.RemoteEntityState> remoteEntities
    ) {
        if (!visible) {
            return;
        }
        if (this.activeZoneId != zoneId || this.activeSubZoneId != subZoneId) {
            this.activeZoneId = zoneId;
            this.activeSubZoneId = subZoneId;
        }
        assetStore.ensureLoadedAndFetchTexture(zoneId, activeSubZoneId);

        ZoneMap zm = assetStore.metadata(zoneId, activeSubZoneId);
        Integer texId = assetStore.textureId(zoneId, activeSubZoneId);
        String zoneName = ZoneNameRegistry.getZoneName(zoneId);

        ImGui.setNextWindowPos(windowPosX, windowPosY, ImGuiCond.Once);
        ImGui.setNextWindowSize(640, 720, ImGuiCond.Once);
        int flags = ImGuiWindowFlags.NoScrollbar | ImGuiWindowFlags.NoScrollWithMouse;
        if (!ImGui.begin("Vana'diel Cartography — " + zoneName + " (Zone " + zoneId + ")###FFXIMapOverlay", flags)) {
            ImGui.end();
            return;
        }

        float span = (zm != null && zm.mapSizePx() > 0) ? (float) zm.mapSizePx() : 640.0f;
        float xOff = (zm != null) ? zm.xOffset() : -304.0f;
        float yOff = (zm != null) ? zm.yOffset() : -304.0f;
        renderHeaderControls(zoneId, playerX, playerZ, span, xOff, yOff);
        ImGui.separator();

        float mapSize = 512.0f;
        float startX = ImGui.getCursorScreenPosX() + 10.0f;
        float startY = ImGui.getCursorScreenPosY() + 10.0f;
        drawMapCanvas(ImGui.getWindowDrawList(), startX, startY, mapSize, texId);
        int markerCount = InGameMapMarkerRenderer.renderMarkersAndPlayer(
                ImGui.getWindowDrawList(), startX, startY, mapSize, span, xOff, yOff,
                playerX, playerZ, playerYaw, zoneInteractions, remoteEntities);

        ImGui.setCursorScreenPos(startX - 20, startY + mapSize + 28);
        ImGui.separator();
        ImGui.textColored(0.85f, 0.85f, 0.85f, 1.0f,
                String.format("Span: %.0fm (%.1fm/cell) | Offsets: X=%.0f, Y=%.0f | Active Markers: %d | Retail Engine: N=+Z, E=+X, Up=-Y",
                        span, span / 16.0f, xOff, yOff, markerCount));
        ImGui.end();
    }

    private void renderHeaderControls(int zoneId, float playerX, float playerZ, float span, float xOff, float yOff) {
        if (ImGui.button("Close Map [M]")) {
            this.visible = false;
        }
        ImGui.sameLine();
        renderFloorSelector(zoneId);
        float[] playerMapPx = worldToMapPixel(playerX, playerZ, span, xOff, yOff);
        String playerGridStr = formatGridCoord(playerMapPx[0], playerMapPx[1]);
        ImGui.text(String.format("Pos: [%s] (X: %.1f, Z: %.1f)", playerGridStr, playerX, playerZ));
    }

    private void renderFloorSelector(int zoneId) {
        List<ZoneMap> mapsForZone = assetStore.mapsForZone(zoneId);
        if (mapsForZone.size() <= 1) {
            return;
        }
        String[] floorNames = new String[mapsForZone.size()];
        int currentIdx = 0;
        for (int i = 0; i < mapsForZone.size(); i++) {
            int subId = mapsForZone.get(i).subZoneId();
            floorNames[i] = "Floor #" + subId;
            if (subId == activeSubZoneId) {
                currentIdx = i;
            }
        }
        ImInt selSub = new ImInt(currentIdx);
        if (ImGui.combo("##FloorSelector", selSub, floorNames)) {
            int selIdx = selSub.get();
            if (selIdx >= 0 && selIdx < mapsForZone.size()) {
                this.activeSubZoneId = mapsForZone.get(selIdx).subZoneId();
                assetStore.ensureLoadedAndFetchTexture(zoneId, activeSubZoneId);
            }
        }
        ImGui.sameLine();
    }

    private static void drawMapCanvas(ImDrawList drawList, float startX, float startY, float mapSize, Integer texId) {
        float endX = startX + mapSize;
        float endY = startY + mapSize;
        drawList.addRectFilled(startX - 8, startY - 8, endX + 8, endY + 8, ImColor.rgba(14, 18, 28, 240), 6.0f);
        drawList.addRect(startX - 1, startY - 1, endX + 1, endY + 1, ImColor.rgba(180, 150, 80, 255), 0.0f, 0, 2.0f);
        if (texId != null && texId > 0) {
            drawList.addImage(texId, startX, startY, endX, endY);
        } else {
            drawList.addRectFilled(startX, startY, endX, endY, ImColor.rgba(30, 40, 55, 255));
            drawList.addText(startX + 160, startY + 240, ImColor.rgba(200, 200, 200, 255), "No In-Game Map Available");
        }
    }

    public static float[] worldToMapPixel(float worldX, float worldZ, float span, float xOff, float yOff) {
        return InGameMapMarkerRenderer.worldToMapPixel(worldX, worldZ, span, xOff, yOff);
    }

    public static String formatGridCoord(float mapPxX, float mapPxY) {
        return InGameMapMarkerRenderer.formatGridCoord(mapPxX, mapPxY);
    }

    @Override
    public void close() {
        assetStore.close();
        this.activeZoneId = -1;
    }
}

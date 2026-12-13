package com.example.client.desktop.ui;

import com.example.client.desktop.input.GamepadSnapshot;
import com.example.client.desktop.util.ZoneNameRegistry;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImBoolean;
import imgui.type.ImInt;
import io.micronaut.context.annotation.Prototype;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Prototype
public class InGamePanel {

    @Getter private boolean pingRequested;
    @Getter private boolean logoutRequested;
    @Getter private boolean characterSelectRequested;
    @Getter private boolean mapToggleRequested;
    @Getter private boolean equipmentDebugToggleRequested;
    @Getter private boolean renderDebugToggleRequested;
    @Getter private int worldWarpRequestedZoneId = -1;
    @Getter private int localPreviewWarpZoneId = -1;

    @Getter @Setter private boolean showZoneLines = true;
    @Setter private boolean equipmentDebugOpen = false;
    @Setter private boolean renderDebugOpen = true;

    private int selectedZoneIndex = 0;
    private static final List<Integer> WARP_ZONE_IDS = ZoneNameRegistry.getRegisteredZoneIds();
    private static final String[] WARP_ZONE_NAMES = WARP_ZONE_IDS.stream()
            .map(id -> ZoneNameRegistry.getZoneName(id) + " (" + id + ")")
            .toArray(String[]::new);

    private String characterName = "";
    private String status = "";
    private String keepAliveStatus = "connected";
    private long lastRttMs = -1;
    private GamepadSnapshot gamepadSnapshot = GamepadSnapshot.DISCONNECTED;
    private String lastGamepadEvent = "";

    public void setContext(String characterName, String sessionId) {
        this.characterName = characterName;
        this.status = "Playing as " + characterName + "\n(session=" + sessionId + ")";
    }

    public void updateKeepAlive(String ks, long rtt) {
        this.keepAliveStatus = ks;
        this.lastRttMs = rtt;
    }

    public void updateGamepadStatus(GamepadSnapshot snapshot, String lastEvent) {
        this.gamepadSnapshot = (snapshot != null) ? snapshot : GamepadSnapshot.DISCONNECTED;
        this.lastGamepadEvent = (lastEvent != null) ? lastEvent : "";
    }

    public void render() {
        ImGui.setNextWindowPos(20, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(380, 740, ImGuiCond.Once);
        ImGui.begin("In Game Session");

        renderSessionSection();
        renderDebugSection();
        renderTravelSection();
        renderControlsSection();

        ImGui.end();
    }

    private void renderSessionSection() {
        ImGui.text(status);
        ImGui.separator();

        ImGui.text("Connection & Heartbeat:");
        if (lastRttMs >= 0) {
            ImGui.textColored(0.2f, 0.9f, 0.3f, 1.0f, "Status: " + keepAliveStatus + " (RTT: " + lastRttMs + "ms)");
        } else {
            ImGui.textColored(0.9f, 0.8f, 0.2f, 1.0f, "Status: " + keepAliveStatus + " (measuring...)");
        }
        if (ImGui.button("Ping Gateway")) {
            pingRequested = true;
        }

        ImGui.separator();
        ImGui.text("Session Navigation:");
        if (ImGui.button("Character Select")) {
            characterSelectRequested = true;
        }
        ImGui.sameLine();
        if (ImGui.button("Sign Out")) {
            logoutRequested = true;
        }
    }

    private void renderDebugSection() {
        ImGui.separator();
        ImGui.text("Debug & Visualization:");
        String equipBtnLabel = equipmentDebugOpen
                ? "Hide Equipment & Animation Debug [F5]"
                : "Equipment & Animation Debug [F5]";
        if (ImGui.button(equipBtnLabel)) {
            equipmentDebugToggleRequested = true;
        }
        String renderBtnLabel = renderDebugOpen
                ? "Hide Render & Frame Timing [F6]"
                : "Render & Frame Timing [F6]";
        if (ImGui.button(renderBtnLabel)) {
            renderDebugToggleRequested = true;
        }
        ImBoolean zoneLinesFlag = new ImBoolean(showZoneLines);
        if (ImGui.checkbox("Show 1px Zone Lines", zoneLinesFlag)) {
            showZoneLines = zoneLinesFlag.get();
        }
    }

    private void renderTravelSection() {
        ImGui.separator();
        ImGui.text("World Cartography & Travel:");
        if (ImGui.button("Toggle Cartography Map [M]")) {
            mapToggleRequested = true;
        }
        ImInt selZone = new ImInt(selectedZoneIndex);
        if (ImGui.combo("Zone", selZone, WARP_ZONE_NAMES)) {
            selectedZoneIndex = selZone.get();
        }
        if (ImGui.button("Zone-Aware Warp")) {
            worldWarpRequestedZoneId = WARP_ZONE_IDS.get(selectedZoneIndex);
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip("Requests authoritative transfer via WorldServer (verifies target zone is online)");
        }
        ImGui.sameLine();
        if (ImGui.button("Local Preview (Debug)")) {
            localPreviewWarpZoneId = WARP_ZONE_IDS.get(selectedZoneIndex);
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip("Loads zone geometry locally for offline exploration without changing server zone state");
        }
    }

    private void renderControlsSection() {
        ImGui.separator();
        ImGui.text("Controller / Gamepad:");
        if (gamepadSnapshot.connected()) {
            ImGui.textColored(0.25f, 0.92f, 0.45f, 1.0f, "Connected: " + gamepadSnapshot.statusSummary());
        } else {
            ImGui.textColored(0.65f, 0.65f, 0.70f, 1.0f, "Status: " + gamepadSnapshot.statusSummary());
        }
        if (!lastGamepadEvent.isBlank()) {
            ImGui.textColored(0.65f, 0.75f, 0.85f, 1.0f, lastGamepadEvent);
        }
        ImGui.bulletText("Left Stick: Walk / Run | A (Cross): Jump");
        ImGui.bulletText("Right Stick: Orbit Cam | R3: Reset Cam");
        ImGui.bulletText("D-Pad Up/Down: Zoom | LT: Strafe Lock | LB/RB: Strafe");
        ImGui.bulletText("Back: Map | Start: Equipment Debug");

        ImGui.separator();
        ImGui.text("Keyboard & Mouse Controls:");
        ImGui.bulletText("W / S / A / D: Move | Space: Jump");
        ImGui.bulletText("Left / Right Arrow (or Q / E): Orbit Cam");
        ImGui.bulletText("Up / Down Arrow: Tilt Cam | Right Drag: Free-Look");
        ImGui.bulletText("PageUp / PageDown: Zoom | Home: Reset Cam");

        ImGui.separator();
        ImGui.text("Tactical Radar:");
        ImGui.bulletText("Center Blip: Local Player | Green: Facing Yaw");
        ImGui.bulletText("Cyan Blips: Nearby Players (Hover for Telemetry)");
    }

    public void clearIntents() {
        pingRequested = false;
        characterSelectRequested = false;
        logoutRequested = false;
        mapToggleRequested = false;
        equipmentDebugToggleRequested = false;
        renderDebugToggleRequested = false;
        worldWarpRequestedZoneId = -1;
        localPreviewWarpZoneId = -1;
    }
}

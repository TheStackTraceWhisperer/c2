package catalyst.client.desktop.state;

import catalyst.sim.volume.ZoneInteraction;
import catalyst.client.engine.scene.SceneActor;
import catalyst.client.engine.scene.WorldScene;
import catalyst.client.engine.math.MatrixMath;
import catalyst.client.engine.world.ZoneNameRegistry;
import catalyst.client.sdk.interp.InterpolatedEntityState;
import catalyst.client.sdk.state.ClientState;
import catalyst.domain.character.JobId;
import catalyst.client.engine.render.FontMojiGlRenderer;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiWindowFlags;

/**
 * Package-private helper rendering 3D-projected actor nameplates and active zoneline banners.
 */
final class InGameNameplateRenderer {

    private InGameNameplateRenderer() {
    }

    static String formatZonelineDestination(ZoneInteraction activeZoneline) {
        if (activeZoneline == null) {
            return "";
        }
        if (activeZoneline.isMogHouse()) {
            return "Mog House";
        }
        Integer targetZoneId = activeZoneline.getTargetZoneId();
        if (targetZoneId != null && targetZoneId > 0) {
            return ZoneNameRegistry.getZoneName(targetZoneId);
        }
        return activeZoneline.getDestId() != null ? activeZoneline.getDestId() : "Unknown Zone";
    }

    static void renderNameplates(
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
        boolean useFontMoji = fontMojiGlRenderer != null;
        if (useFontMoji) {
            fontMojiGlRenderer.begin(fbWidth, fbHeight);
        }

        renderLocalNameplate(
                clientState, localCharacterName, proj, view, fbWidth, fbHeight, worldScene, fontMojiGlRenderer);
        renderRemoteNameplates(
                clientState, proj, view, fbWidth, fbHeight, now, worldScene, fontMojiGlRenderer);

        if (useFontMoji) {
            renderZonelinePrompt(fontMojiGlRenderer, activeZoneline, fbWidth);
            fontMojiGlRenderer.flush();
        }
    }

    private static void renderLocalNameplate(
            ClientState clientState,
            String localCharacterName,
            float[] proj,
            float[] view,
            int fbWidth,
            int fbHeight,
            WorldScene worldScene,
            FontMojiGlRenderer fontMojiGlRenderer
    ) {
        SceneActor localActor = worldScene != null ? worldScene.getLocalPlayerActor() : null;
        float offsetY = resolveActorNameplateOffsetY(localActor, 2.0f);
        float[] screen = MatrixMath.projectToScreen(
                clientState.getX(), clientState.getY() - offsetY, clientState.getZ(),
                proj, view, fbWidth, fbHeight
        );
        if (screen == null) {
            return;
        }
        if (fontMojiGlRenderer != null) {
            fontMojiGlRenderer.queueCenteredText(
                    localCharacterName, screen[0], screen[1], 1.0f, 0.51f, 0.82f, 1.0f, 1.0f);
        } else {
            drawBillboardLabel(screen[0], screen[1], "##nameplate_local", localCharacterName, 0.4f, 0.8f, 1.0f);
        }
    }

    private static void renderRemoteNameplates(
            ClientState clientState,
            float[] proj,
            float[] view,
            int fbWidth,
            int fbHeight,
            long now,
            WorldScene worldScene,
            FontMojiGlRenderer fontMojiGlRenderer
    ) {
        for (var entity : clientState.getRemoteEntities().values()) {
            InterpolatedEntityState interp = clientState.sampleInterpolatedEntity(entity.characterId(), now);
            float dx = interp.x() - clientState.getX();
            float dz = interp.z() - clientState.getZ();
            if (dx * dx + dz * dz > 2500.0f) {
                continue;
            }
            SceneActor remoteActor = worldScene != null ? worldScene.getActor(entity.characterId()) : null;
            float offsetY = resolveActorNameplateOffsetY(remoteActor, 1.9f);
            float[] screen = MatrixMath.projectToScreen(
                    interp.x(), interp.y() - offsetY, interp.z(), proj, view, fbWidth, fbHeight);
            if (screen != null) {
                drawRemoteLabel(entity, screen, fontMojiGlRenderer);
            }
        }
    }

    private static void drawRemoteLabel(
            ClientState.RemoteEntityState entity,
            float[] screen,
            FontMojiGlRenderer fontMojiGlRenderer
    ) {
        boolean isNpc = entity.mainJobId() == JobId.NPC;
        String label = isNpc
                ? "[NPC] " + entity.name()
                : entity.name() + " (" + JobId.toAbbreviation(entity.mainJobId()) + " Lv" + entity.level() + ")";
        if (fontMojiGlRenderer != null) {
            float r = isNpc ? 1.00f : 0.51f;
            float g = isNpc ? 0.86f : 0.82f;
            float b = isNpc ? 0.39f : 1.00f;
            fontMojiGlRenderer.queueCenteredText(label, screen[0], screen[1], 1.0f, r, g, b, 1.0f);
            return;
        }
        float r = isNpc ? 0.95f : 0.40f;
        float g = 0.80f;
        float b = isNpc ? 0.25f : 1.00f;
        drawBillboardLabel(screen[0], screen[1], "##nameplate_" + entity.characterId(), label, r, g, b);
    }

    private static void renderZonelinePrompt(
            FontMojiGlRenderer fontMojiGlRenderer,
            ZoneInteraction activeZoneline,
            int fbWidth
    ) {
        if (activeZoneline == null) {
            return;
        }
        fontMojiGlRenderer.queueCenteredText(
                "[ZONELINE] Gate to " + formatZonelineDestination(activeZoneline),
                fbWidth * 0.5f,
                36.0f,
                1.0f,
                0.55f, 0.96f, 0.60f, 1.0f
        );
    }

    static float resolveActorNameplateOffsetY(SceneActor actor, float fallbackHeight) {
        if (actor == null || actor.getVisualModel() == null) {
            return fallbackHeight;
        }
        return actor.getVisualModel().resolveNameplateHeightOffset(fallbackHeight);
    }

    static void drawBillboardLabel(
            float screenX, float screenY, String windowId, String text, float r, float g, float b
    ) {
        int flags = ImGuiWindowFlags.NoDecoration
                | ImGuiWindowFlags.NoInputs
                | ImGuiWindowFlags.NoBackground
                | ImGuiWindowFlags.AlwaysAutoResize;
        ImGui.setNextWindowPos(screenX - 60, screenY, ImGuiCond.Always);
        ImGui.begin(windowId, flags);
        ImGui.textColored(r, g, b, 1.0f, text);
        ImGui.end();
    }
}

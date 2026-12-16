package catalyst.client.desktop.ui;

import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.animation.AnimationClipEntry;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.animation.AnimationController;
import catalyst.client.engine.character.CharacterAssetCache;
import catalyst.client.engine.animation.AnimationOverrideMode;
import catalyst.client.engine.animation.AnimationState;
import imgui.ImGui;
import imgui.flag.ImGuiCol;

import java.nio.file.Path;

/**
 * Package-private locomotion override, emote loader, and clip browser helper
 * extracted from {@link EquipmentDebugPanel}.
 */
final class EquipmentDebugAnimationSection {

    private record StateButton(String label, AnimationState state, boolean newRow) {
    }

    private static final StateButton[] STATE_BUTTONS = {
            new StateButton("Idle", AnimationState.IDLE, false),
            new StateButton("Walk", AnimationState.WALK, false),
            new StateButton("Run", AnimationState.RUN, false),
            new StateButton("Rest / Heal", AnimationState.REST, true),
            new StateButton("Sit", AnimationState.SIT, false),
            new StateButton("Combat", AnimationState.COMBAT, false),
            new StateButton("Dead", AnimationState.DEAD, false)
    };

    private final EquipmentClipBrowserSection clipBrowser = new EquipmentClipBrowserSection();

    private AnimationOverrideMode savedOverrideMode = AnimationOverrideMode.AUTO;
    private AnimationState savedOverrideState = AnimationState.IDLE;
    private String savedOverrideClipId = null;
    private boolean savedPaused = false;
    private boolean savedLooping = true;
    private float savedPlaybackSpeed = 1.0f;
    private boolean savedCancelOnMove = true;

    void clearLoadingState() {
        clipBrowser.clearLoadingState();
    }

    void clearTargetAndLoading() {
        clipBrowser.clearTargetAndLoading();
    }

    void updateEmoteTargetForSwap(RaceGenderConfig raceForSwap) {
        clipBrowser.updateEmoteTargetForSwap(raceForSwap);
    }

    void resetToDefaults(CharacterInstance currentInstance) {
        savedOverrideMode = AnimationOverrideMode.AUTO;
        savedOverrideClipId = null;
        savedPaused = false;
        savedLooping = true;
        savedPlaybackSpeed = 1.0f;
        if (currentInstance != null) {
            currentInstance.getLocomotion().clearOverride();
        }
    }

    void ensureRaceEmotesLoadedIfPlayable(
            boolean pendingSwap,
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            CharacterInstance currentInstance
    ) {
        clipBrowser.ensureRaceEmotesLoadedIfPlayable(
                pendingSwap, asyncLoader, ffxiRoot, assetCache, race, currentInstance);
    }

    void render(
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig selectedRace,
            CharacterInstance currentInstance,
            String[] clipGroupLabels
    ) {
        if (currentInstance == null) {
            ImGui.textDisabled("No active local character model loaded.");
            return;
        }
        AnimationController controller = currentInstance.getLocomotion();
        AnimationOverrideMode activeMode = controller.getOverrideMode();
        if (activeMode == AnimationOverrideMode.AUTO && savedOverrideMode != AnimationOverrideMode.AUTO) {
            savedOverrideMode = AnimationOverrideMode.AUTO;
        }

        ImGui.text("Active Mode: " + EquipmentPlaybackControls.formatActiveMode(controller));
        renderModeButtons(controller, activeMode);
        ImGui.separator();
        EquipmentPlaybackControls.render(controller, this::captureAnimationSettings);
        ImGui.separator();
        clipBrowser.renderEmotesAndClips(
                asyncLoader, ffxiRoot, assetCache, selectedRace, currentInstance,
                controller, activeMode, clipGroupLabels, this::captureAnimationSettings);
    }

    private void renderModeButtons(AnimationController controller, AnimationOverrideMode activeMode) {
        if (renderModeButton("Auto", activeMode == AnimationOverrideMode.AUTO)) {
            controller.transitionToAuto();
            captureAnimationSettings(controller);
        }
        for (StateButton btn : STATE_BUTTONS) {
            if (!btn.newRow()) {
                ImGui.sameLine();
            }
            boolean selected = activeMode == AnimationOverrideMode.STATE
                    && controller.getOverrideState() == btn.state();
            if (renderModeButton(btn.label(), selected)) {
                controller.setOverrideState(btn.state());
                captureAnimationSettings(controller);
            }
        }
        ImGui.sameLine();
        if (renderModeButton("T-Pose", activeMode == AnimationOverrideMode.T_POSE)) {
            controller.setOverrideTPose();
            captureAnimationSettings(controller);
        }
    }

    private void captureAnimationSettings(AnimationController controller) {
        savedOverrideMode = controller.getOverrideMode();
        savedOverrideState = controller.getOverrideState();
        AnimationClipEntry clip = controller.getOverrideClip();
        savedOverrideClipId = clip != null ? clip.clipId() : null;
        savedPaused = controller.isOverridePaused();
        savedLooping = controller.isOverrideLooping();
        savedPlaybackSpeed = controller.getOverridePlaybackSpeed();
        savedCancelOnMove = controller.isCancelOverrideOnMove();
    }

    void applySavedAnimationSettings(AnimationController controller) {
        controller.setOverrideLooping(savedLooping);
        controller.setOverridePlaybackSpeed(savedPlaybackSpeed);
        controller.setCancelOverrideOnMove(savedCancelOnMove);
        switch (savedOverrideMode) {
            case AUTO -> controller.clearOverride();
            case STATE -> controller.setOverrideStateImmediate(savedOverrideState);
            case T_POSE -> controller.setOverrideTPose();
            case CLIP -> {
                if (savedOverrideClipId != null && !controller.setOverrideClip(savedOverrideClipId)) {
                    controller.clearOverride();
                }
            }
        }
        controller.setOverridePaused(savedPaused);
    }

    private static boolean renderModeButton(String label, boolean active) {
        if (active) {
            ImGui.pushStyleColor(ImGuiCol.Button, 0.20f, 0.55f, 0.30f, 1.0f);
            ImGui.pushStyleColor(ImGuiCol.ButtonHovered, 0.25f, 0.65f, 0.36f, 1.0f);
        }
        boolean clicked = ImGui.button(label);
        if (active) {
            ImGui.popStyleColor(2);
        }
        return clicked;
    }
}

package catalyst.client.desktop.ui;

import catalyst.client.engine.animation.AnimationClipEntry;
import catalyst.client.engine.animation.AnimationController;
import imgui.ImGui;
import imgui.type.ImBoolean;

import java.util.function.Consumer;

/**
 * Package-private playback controls, scrub slider, and active-mode formatter
 * extracted from {@link EquipmentDebugAnimationSection}.
 */
final class EquipmentPlaybackControls {

    private EquipmentPlaybackControls() {
    }

    static void render(
            AnimationController controller,
            Consumer<AnimationController> onUpdated
    ) {
        boolean isPaused = controller.isOverridePaused();
        if (ImGui.button(isPaused ? "Play" : "Pause")) {
            controller.setOverridePaused(!isPaused);
            onUpdated.accept(controller);
        }
        ImGui.sameLine();
        ImBoolean loopBox = new ImBoolean(controller.isOverrideLooping());
        if (ImGui.checkbox("Loop", loopBox)) {
            controller.setOverrideLooping(loopBox.get());
            onUpdated.accept(controller);
        }
        ImGui.sameLine();
        ImBoolean cancelBox = new ImBoolean(controller.isCancelOverrideOnMove());
        if (ImGui.checkbox("Cancel on Move", cancelBox)) {
            controller.setCancelOverrideOnMove(cancelBox.get());
            onUpdated.accept(controller);
        }
        ImGui.sameLine();
        if (ImGui.button("Reset to Auto")) {
            controller.clearOverride();
            controller.setOverridePlaybackSpeed(1.0f);
            controller.setOverrideLooping(true);
            controller.setOverridePaused(false);
            onUpdated.accept(controller);
        }

        float[] speedArr = {controller.getOverridePlaybackSpeed()};
        if (ImGui.sliderFloat("Speed", speedArr,
                AnimationController.MIN_OVERRIDE_SPEED,
                AnimationController.MAX_OVERRIDE_SPEED,
                "%.2fx")) {
            controller.setOverridePlaybackSpeed(speedArr[0]);
            onUpdated.accept(controller);
        }
        renderTimeScrubSlider(controller);
    }

    private static void renderTimeScrubSlider(AnimationController controller) {
        float duration = controller.getActiveOverrideDurationSeconds();
        float maxScrub = duration > 0.0f ? duration : 2.0f;
        double currentTime = controller.getOverrideTime();
        float displayTime = (duration > 0.0f && controller.isOverrideLooping() && !controller.isPlayingTransition())
                ? (float) (currentTime % duration)
                : (float) Math.min(currentTime, maxScrub);
        float[] timeArr = {displayTime};
        if (ImGui.sliderFloat("Time", timeArr, 0.0f, maxScrub, "%.2fs")) {
            controller.setOverrideTime(timeArr[0]);
        }
    }

    static String formatActiveMode(AnimationController controller) {
        String transSuffix = controller.isPlayingTransition()
                ? " (" + controller.getActiveTransitionDisplayName()
                + " [" + controller.getActiveTransitionClipId() + "])"
                : "";
        return switch (controller.getOverrideMode()) {
            case AUTO -> "AUTO (" + controller.getTargetState().name() + ")" + transSuffix;
            case STATE -> "STATE: " + controller.getOverrideState().name() + transSuffix;
            case T_POSE -> "T-POSE";
            case CLIP -> {
                AnimationClipEntry clip = controller.getOverrideClip();
                yield clip != null ? "CLIP: " + clip.displayName() + " [" + clip.clipId() + "]" : "CLIP";
            }
        };
    }
}

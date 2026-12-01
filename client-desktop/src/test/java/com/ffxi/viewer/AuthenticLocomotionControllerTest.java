package com.ffxi.viewer;

import com.ffxi.model.AnimationKeyFrame;
import com.ffxi.model.JointAnimation;
import com.ffxi.model.Quat4f;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonJoint;
import com.ffxi.model.SkeletonResource;
import com.ffxi.model.Vec3f;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.ClipCategory;
import com.ffxi.viewer.AuthenticLocomotionController.OverrideMode;
import com.ffxi.viewer.AuthenticLocomotionController.State;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticLocomotionControllerTest {

    private static SkeletonResource twoJointSkeleton() {
        return new SkeletonResource(
                "skel", "S29_Skeleton", 0, 0x40, 0x30,
                0, 0, 2, 0, 0, 0,
                List.of(
                        new SkeletonJoint(0, 255, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0)),
                        new SkeletonJoint(1, 0, new Quat4f(0, 0, 0, 1), new Vec3f(0, -1, 0))
                ),
                List.of(),
                List.of()
        );
    }

    private static SkeletonAnimationResource animation(String sectionId, int jointIndex, float startTx, float endTx, int frameCount) {
        List<AnimationKeyFrame> frames = new java.util.ArrayList<>(frameCount);
        for (int i = 0; i < frameCount; i++) {
            float t = frameCount > 1 ? (float) i / (frameCount - 1) : 0.0f;
            float tx = startTx + (endTx - startTx) * t;
            frames.add(new AnimationKeyFrame(0, 0, 0, 1, tx, 0, 0, 1, 1, 1));
        }
        return new SkeletonAnimationResource(
                sectionId, "S2B_SkeletonAnimation", 0, 0x80, 0x70,
                0, 2, frameCount, 1.0f, 0,
                List.of(new JointAnimation(jointIndex, frames))
        );
    }

    @Test
    @DisplayName("Auto-pairs *0/*1 clips from base and extra emote animations with categories and durations")
    void testAutoPairingAndExtraAnimations() {
        SkeletonResource skeleton = twoJointSkeleton();
        List<SkeletonAnimationResource> slot0 = List.of(
                animation("idl0", 0, 0.0f, 0.0f, 31),
                animation("wlk0", 0, 0.0f, 1.0f, 31),
                animation("si10", 0, 0.5f, 0.5f, 31),
                animation("si11", 1, 0.2f, 0.4f, 31)
        );
        List<SkeletonAnimationResource> slot1 = List.of(
                animation("idl1", 1, 0.0f, 0.0f, 31),
                animation("wlk1", 1, 0.0f, 1.0f, 31)
        );

        AuthenticLocomotionController controller = new AuthenticLocomotionController(skeleton, slot0, slot1);
        List<AnimationClipEntry> baseClips = controller.getAvailableClips();
        assertEquals(3, baseClips.size());

        AnimationClipEntry sit = baseClips.stream().filter(c -> c.clipId().equals("si1")).findFirst().orElseThrow();
        assertEquals(ClipCategory.SIT_REST, sit.category());
        assertNotNull(sit.lower());
        assertNotNull(sit.upper());
        assertEquals(1.0f, sit.durationSeconds(), 1e-4f);

        // Lazily attach retail emote animations
        controller.setExtraAnimations(List.of(
                animation("bow0", 0, 0.0f, 2.0f, 61),
                animation("bow1", 1, 0.0f, 3.0f, 61),
                animation("wav0", 0, 0.0f, 1.0f, 31),
                animation("wav1", 1, 1.0f, 4.0f, 31)
        ));

        List<AnimationClipEntry> withEmotes = controller.getAvailableClips();
        assertEquals(5, withEmotes.size());
        AnimationClipEntry bow = withEmotes.stream().filter(c -> c.clipId().equals("bow")).findFirst().orElseThrow();
        assertEquals("Bow", bow.displayName());
        assertEquals(ClipCategory.EMOTE, bow.category());
        assertEquals(2.0f, bow.durationSeconds(), 1e-4f);
        assertNotNull(bow.lower());
        assertNotNull(bow.upper());
    }

    @Test
    @DisplayName("Override modes (STATE, T_POSE, CLIP), pause, speed clamp, scrub, and one-shot hold work accurately")
    void testOverrideModesAndPlaybackControls() {
        SkeletonResource skeleton = twoJointSkeleton();
        AuthenticLocomotionController controller = new AuthenticLocomotionController(
                skeleton,
                List.of(animation("idl0", 1, 0.0f, 0.0f, 31), animation("ded0", 1, 5.0f, 5.0f, 31)),
                List.of(animation("idl1", 1, 0.0f, 0.0f, 31))
        );
        controller.setExtraAnimations(List.of(
                animation("bow0", 1, 0.0f, 10.0f, 31),
                animation("bow1", 1, 0.0f, 10.0f, 31)
        ));

        // T-Pose override returns bind pose regardless of animation deltas
        controller.setOverrideTPose();
        assertEquals(OverrideMode.T_POSE, controller.getOverrideMode());
        Matrix4f[] tPose = controller.computePoseMatrices();
        assertEquals(2, tPose.length);
        assertEquals(0.0f, tPose[1].m30(), 1e-4f);
        assertEquals(-1.0f, tPose[1].m31(), 1e-4f);

        // Forced state override (DEAD) evaluates dead animation while idle
        controller.setOverrideState(State.DEAD);
        assertEquals(OverrideMode.STATE, controller.getOverrideMode());
        Matrix4f[] deadPose = controller.computePoseMatrices();
        assertEquals(5.0f, deadPose[1].m30(), 1e-4f);

        // Clip override with speed clamping, pause, scrub, and one-shot clamping
        assertTrue(controller.setOverrideClip("bow"));
        assertFalse(controller.setOverrideClip("nonexistent_clip"));
        assertEquals(OverrideMode.CLIP, controller.getOverrideMode());
        assertEquals(1.0f, controller.getActiveOverrideDurationSeconds(), 1e-4f);

        // Speed clamping to [0.1, 2.0]
        controller.setOverridePlaybackSpeed(5.0f);
        assertEquals(2.0f, controller.getOverridePlaybackSpeed(), 1e-5f);
        controller.setOverridePlaybackSpeed(0.01f);
        assertEquals(0.1f, controller.getOverridePlaybackSpeed(), 1e-5f);
        controller.setOverridePlaybackSpeed(0.5f);

        // Advance with speed=0.5x
        controller.update(0.4f, 0, 0.0f);
        assertEquals(0.2, controller.getOverrideTime(), 1e-4);

        // Pause freezes overrideTime
        controller.setOverridePaused(true);
        controller.update(0.5f, 0, 0.0f);
        assertEquals(0.2, controller.getOverrideTime(), 1e-4);

        // Manual time scrub works while paused
        controller.setOverrideTime(0.5);
        assertEquals(0.5, controller.getOverrideTime(), 1e-4);
        Matrix4f[] midBowPose = controller.computePoseMatrices();
        assertEquals(5.0f, midBowPose[1].m30(), 0.2f);

        // One-shot mode clamps at last unique frame so it holds final pose instead of wrapping/blending back to frame 0
        controller.setOverridePaused(false);
        controller.setOverrideLooping(false);
        controller.setOverridePlaybackSpeed(1.0f);
        controller.update(2.0f, 0, 0.0f);
        assertEquals(29.0 / 30.0, controller.getOverrideTime(), 1e-4,
                "One-shot clip must clamp at last unique keyframe (29/30s)");
        Matrix4f[] endBowPose = controller.computePoseMatrices();
        assertTrue(endBowPose[1].m30() > 9.5f, "One-shot final pose must hold near end displacement");
    }

    @Test
    @DisplayName("cancelOverrideOnMove cancels active override back to AUTO on movement and preserves override when disabled")
    void testCancelOverrideOnMove() {
        SkeletonResource skeleton = twoJointSkeleton();
        AuthenticLocomotionController controller = new AuthenticLocomotionController(
                skeleton,
                List.of(animation("idl0", 0, 0, 0, 31), animation("wlk0", 0, 0, 1, 31), animation("run0", 0, 0, 2, 31)),
                List.of()
        );
        controller.setExtraAnimations(List.of(animation("wav0", 1, 0, 1, 31)));

        // When cancelOverrideOnMove == false, movement does NOT cancel override
        controller.setCancelOverrideOnMove(false);
        assertTrue(controller.setOverrideClip("wav"));
        controller.update(0.016f, 1, 5.0f);
        assertEquals(OverrideMode.CLIP, controller.getOverrideMode());

        // When cancelOverrideOnMove == true (retail FFXI behavior), non-zero movement cancels override back to AUTO
        controller.setCancelOverrideOnMove(true);
        controller.update(0.016f, 1, 5.0f);
        assertEquals(OverrideMode.AUTO, controller.getOverrideMode());
        assertNotEquals(State.IDLE, controller.getTargetState());
    }
}

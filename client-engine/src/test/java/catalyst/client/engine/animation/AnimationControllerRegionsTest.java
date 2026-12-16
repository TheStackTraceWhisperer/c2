package catalyst.client.engine.animation;


import catalyst.sim.movement.StrafeDirection;
import catalyst.domain.character.MovementFlags;
import catalyst.dat.model.AnimationKeyFrame;
import catalyst.dat.model.JointAnimation;
import catalyst.dat.model.Quat4f;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.Vec3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnimationControllerRegionsTest {

    private static SkeletonResource threeJointSkeleton() {
        return new SkeletonResource(
                "skel", "S29_Skeleton", 0, 0x40, 0x30,
                0, 0, 3, 0, 0, 0,
                List.of(
                        new SkeletonJoint(0, 255, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0)),
                        new SkeletonJoint(1, 0, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0)),
                        new SkeletonJoint(2, 0, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0))
                ),
                List.of(),
                List.of()
        );
    }

    private static SkeletonAnimationResource constAnim(String id, int jointIndex, float tx, int frames) {
        List<AnimationKeyFrame> kfs = java.util.Collections.nCopies(
                frames, new AnimationKeyFrame(0, 0, 0, 1, tx, 0, 0, 1, 1, 1));
        return new SkeletonAnimationResource(
                id, "S2B_SkeletonAnimation", 0, 0x80, 0x70,
                0, 3, frames, 1.0f, 0,
                List.of(new JointAnimation(jointIndex, kfs))
        );
    }

    @Test
    @DisplayName("Directional strafe selects mvb/mvr/mvl while running and falls back cleanly when missing")
    void testDirectionalStrafeAndJump() {
        SkeletonResource skeleton = threeJointSkeleton();
        AnimationController controller = new AnimationController(
                skeleton,
                List.of(
                        constAnim("idl0", 1, 0.0f, 31),
                        constAnim("wlk0", 1, 1.0f, 31),
                        constAnim("run0", 1, 2.0f, 31),
                        constAnim("mvr0", 1, 3.0f, 31),
                        constAnim("mvb0", 1, 4.0f, 31),
                        constAnim("mvl0", 1, 5.0f, 31),
                        constAnim("jmp0", 1, 6.0f, 16)
                ),
                List.of()
        );

        // Ramp up moveRatio into RUN
        for (int i = 0; i < 10; i++) {
            controller.update(0.05f, MovementFlags.FORWARD, 5.0f, StrafeDirection.RIGHT);
        }
        // Complete 16-tick blend
        for (int i = 0; i < 20; i++) {
            controller.update(0.05f, MovementFlags.FORWARD, 5.0f, StrafeDirection.RIGHT);
        }
        assertEquals(3.0f, controller.computePoseMatrices()[1].m30(), 1e-3f);

        // Switch to BACK (mvb) and finish blend
        for (int i = 0; i < 20; i++) {
            controller.update(0.05f, MovementFlags.BACKWARD, 5.0f, StrafeDirection.BACK);
        }
        assertEquals(4.0f, controller.computePoseMatrices()[1].m30(), 1e-3f);

        // Switch to LEFT (mvl) and finish blend
        for (int i = 0; i < 20; i++) {
            controller.update(0.05f, MovementFlags.STRAFE_LEFT, 5.0f, StrafeDirection.LEFT);
        }
        assertEquals(5.0f, controller.computePoseMatrices()[1].m30(), 1e-3f);

        // Trigger jump
        assertTrue(controller.playJump());
        assertFalse(controller.playOverlay("nonexistent_clip", MotionRegion.OVERLAY, 8.0f));
    }

    @Test
    @DisplayName("Overlay playback (ina/dfi) layers on top of running legs without interrupting joint 0")
    void testOverlayPlaybackWhileRunning() {
        SkeletonResource skeleton = threeJointSkeleton();
        AnimationController controller = new AnimationController(
                skeleton,
                List.of(
                        constAnim("idl0", 1, 0.0f, 31),
                        constAnim("run0", 1, 2.0f, 31),
                        constAnim("ina1", 2, 8.0f, 11),
                        constAnim("dfi1", 2, -6.0f, 11)
                ),
                List.of(
                        constAnim("run1", 2, 1.0f, 31)
                )
        );

        // Start running
        for (int i = 0; i < 25; i++) {
            controller.update(0.05f, MovementFlags.FORWARD, 5.0f, StrafeDirection.FORWARD);
        }
        Matrix4f[] runningPose = controller.computePoseMatrices();
        assertEquals(2.0f, runningPose[1].m30(), 1e-3f);
        assertEquals(1.0f, runningPose[2].m30(), 1e-3f);

        // Play draw-weapon overlay in region 5
        assertTrue(controller.playOverlay("ina", MotionRegion.OVERLAY, 4.0f));
        controller.update(4.0f / 60.0f, MovementFlags.FORWARD, 5.0f, StrafeDirection.FORWARD);

        Matrix4f[] overlayPose = controller.computePoseMatrices();
        assertEquals(2.0f, overlayPose[1].m30(), 1e-3f, "Running legs on joint 1 must remain uninterrupted");
        assertEquals(8.0f, overlayPose[2].m30(), 1e-3f, "Overlay on joint 2 must apply over running upper body");

        // Play hit flinch overlay
        assertTrue(controller.playOverlay("dfi", MotionRegion.OVERLAY, 4.0f));
        controller.update(4.0f / 60.0f, MovementFlags.FORWARD, 5.0f, StrafeDirection.FORWARD);
        Matrix4f[] flinchPose = controller.computePoseMatrices();
        assertEquals(2.0f, flinchPose[1].m30(), 1e-3f);
        assertTrue(flinchPose[2].m30() < 0.0f, "Hit flinch overlay should pull joint 2 negative");
    }
}

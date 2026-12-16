package catalyst.client.engine.animation;

import catalyst.dat.model.AnimationKeyFrame;
import catalyst.dat.model.JointAnimation;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.client.engine.animation.MotionRegionQueue.EnqueueOptions;
import catalyst.client.engine.animation.MotionRegionQueue.Layer;
import catalyst.client.engine.animation.MotionRegionQueue.PoseSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MotionRegionQueueTest {

    private static SkeletonAnimationResource anim(String id, int frameCount, float keyFrameDuration) {
        List<AnimationKeyFrame> frames = new ArrayList<>(frameCount);
        for (int i = 0; i < frameCount; i++) {
            frames.add(new AnimationKeyFrame(0, 0, 0, 1, i, 0, 0, 1, 1, 1));
        }
        return new SkeletonAnimationResource(
                id, "S2B_SkeletonAnimation", 0, 0x80, 0x70,
                0, 1, frameCount, keyFrameDuration, 0,
                List.of(new JointAnimation(0, frames))
        );
    }

    @Test
    @DisplayName("Carried start frame preserves cycle fraction plus half-blend lead matching motionq.rs")
    void testCarryPhaseContinuity() {
        // Halfway through 40-frame cycle (41 keys -> 40 loop frames) at speed 1 -> 20-frame cycle, 16-tick blend
        float carried = MotionRegionEntry.computeCarriedStartFrame(20.0f, 40.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f);
        assertEquals(14.0f, carried, 1e-4f);

        // Wraps past end
        float wrapped = MotionRegionEntry.computeCarriedStartFrame(38.0f, 40.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f);
        assertEquals(3.0f, wrapped, 1e-4f);

        // Zero old length starts at 0
        assertEquals(0.0f,
                MotionRegionEntry.computeCarriedStartFrame(5.0f, 0.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f), 1e-4f);
    }

    @Test
    @DisplayName("More than 3 entries in a region fast-fades the oldest in 1 tick")
    void testThreeEntryCapFastFadesOldest() {
        MotionRegionQueue queue = new MotionRegionQueue();
        EnqueueOptions opt = EnqueueOptions.looping(1.0f, 16.0f, true);
        for (int i = 1; i <= 4; i++) {
            queue.enqueue(MotionRegion.LOWER, anim("a" + i, 41, 1.0f), opt);
        }
        assertEquals(4, queue.regionEntryCount(MotionRegion.LOWER));
        queue.tickTicks(1.0f);
        assertEquals(3, queue.regionEntryCount(MotionRegion.LOWER));
    }

    @Test
    @DisplayName("Linear blend-in and fade-out completes in 16 ticks")
    void testBlendInAndOutOver16Ticks() {
        MotionRegionQueue queue = new MotionRegionQueue();
        SkeletonAnimationResource wlk = anim("wlk0", 41, 1.0f);
        SkeletonAnimationResource run = anim("run0", 21, 1.0f);

        queue.enqueue(MotionRegion.LOWER, wlk, EnqueueOptions.looping(1.0f, 16.0f, true));
        assertEquals(1.0f, queue.latestWeight(MotionRegion.LOWER), 1e-4f);

        queue.tickTicks(16.0f);
        queue.enqueue(MotionRegion.LOWER, run, EnqueueOptions.looping(1.0f, 16.0f, true));
        queue.tickTicks(8.0f);
        assertEquals(2, queue.regionEntryCount(MotionRegion.LOWER));
        assertEquals(0.5f, queue.latestWeight(MotionRegion.LOWER), 1e-4f);

        queue.tickTicks(8.0f);
        assertEquals(1, queue.regionEntryCount(MotionRegion.LOWER));
        assertEquals(1.0f, queue.latestWeight(MotionRegion.LOWER), 1e-4f);
    }

    @Test
    @DisplayName("Snapshot orders body regions MOUTH..LOWER before overlays and keeps overlay independent of legs")
    void testRegionPriorityAndOverlayOnTopOfRunning() {
        MotionRegionQueue queue = new MotionRegionQueue();
        SkeletonAnimationResource runLower = anim("run0", 21, 1.0f);
        SkeletonAnimationResource runUpper = anim("run1", 21, 1.0f);
        SkeletonAnimationResource runSkirt = anim("run2", 21, 1.0f);
        SkeletonAnimationResource drawOverlay = anim("ina1", 11, 1.0f);

        queue.enqueueBodyMotion(
                Map.of(0, runLower, 1, runUpper, 2, runSkirt),
                EnqueueOptions.looping(1.0f, 16.0f, false)
        );
        assertTrue(queue.enqueueOverlay(
                MotionRegion.OVERLAY,
                List.of(drawOverlay),
                EnqueueOptions.oneShot(1.0f, 4.0f, 4.0f)
        ));

        queue.tickTicks(4.0f);
        PoseSnapshot snap = queue.snapshot();
        List<Layer> layers = snap.layers();
        assertEquals(4, layers.size());
        assertEquals(MotionRegion.SKIRT, layers.get(0).region());
        assertEquals(MotionRegion.UPPER, layers.get(1).region());
        assertEquals(MotionRegion.LOWER, layers.get(2).region());
        assertEquals(MotionRegion.OVERLAY, layers.get(3).region());
        assertEquals(1.0f, snap.primaryOverlayWeight(), 1e-4f);

        // Advance tick-by-tick past one-shot duration (20 ticks) + fadeOutTicks (4 ticks) so overlay fades out
        for (int i = 0; i < 25; i++) {
            queue.tickTicks(1.0f);
        }
        assertEquals(0, queue.regionEntryCount(MotionRegion.OVERLAY));
        assertEquals(1, queue.regionEntryCount(MotionRegion.LOWER));
    }

    @Test
    @DisplayName("fadeRegion, setPlaybackRate, latestFrame, clear, and toString expose inspectable lifecycle")
    void testFadeRateClearAndInspectability() {
        MotionRegionQueue queue = new MotionRegionQueue();
        assertEquals("MotionRegionQueue{empty}", queue.toString());

        queue.enqueue(MotionRegion.LOWER, anim("wlk0", 41, 1.0f), EnqueueOptions.looping(1.0f, 1.0f, false));
        queue.enqueueOverlay(MotionRegion.OVERLAY, List.of(anim("ina1", 21, 1.0f)),
                EnqueueOptions.looping(1.0f, 2.0f, false));
        queue.setPlaybackRate(2.0f);
        queue.tickTicks(2.0f);

        assertEquals(2.0f, queue.latestFrame(MotionRegion.LOWER), 1e-4f);
        assertTrue(queue.toString().contains("LOWER[wlk0["));
        assertTrue(queue.toString().contains("OVERLAY[ina1["));

        queue.fadeRegion(MotionRegion.OVERLAY, 2.0f);
        queue.tickTicks(3.0f);
        assertEquals(0, queue.regionEntryCount(MotionRegion.OVERLAY));

        queue.clear();
        assertEquals(0, queue.regionEntryCount(MotionRegion.LOWER));
        assertFalse(queue.isDone());
    }
}

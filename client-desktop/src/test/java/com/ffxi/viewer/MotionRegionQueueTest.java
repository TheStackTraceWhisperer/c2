package com.ffxi.viewer;

import com.ffxi.model.AnimationKeyFrame;
import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.viewer.MotionRegionQueue.EnqueueOptions;
import com.ffxi.viewer.MotionRegionQueue.Layer;
import com.ffxi.viewer.MotionRegionQueue.PoseSnapshot;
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
    @DisplayName("carryPhase preserves cycle fraction plus half-blend advance matching motionq.rs")
    void testCarryPhaseContinuity() {
        // Halfway through 40-frame cycle (41 keys -> 40 loop frames) at speed 1 -> 20-frame cycle, 16-tick blend
        float carried = MotionRegionQueue.carryPhase(20.0f, 40.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f);
        assertEquals(14.0f, carried, 1e-4f);

        // Wraps past end
        float wrapped = MotionRegionQueue.carryPhase(38.0f, 40.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f);
        assertEquals(3.0f, wrapped, 1e-4f);

        // Zero old length starts at 0
        assertEquals(0.0f, MotionRegionQueue.carryPhase(5.0f, 0.0f, 1.0f, 20.0f, 1.0f, 1.0f, 16.0f), 1e-4f);
    }

    @Test
    @DisplayName("More than 3 entries in a region fast-fades the oldest in 1 tick")
    void testThreeEntryCapFastFadesOldest() {
        MotionRegionQueue queue = new MotionRegionQueue();
        EnqueueOptions opt = EnqueueOptions.status(1.0f, 16.0f, true);
        for (int i = 1; i <= 4; i++) {
            queue.enqueue(MotionRegionQueue.REGION_LOWER, anim("a" + i, 41, 1.0f), opt);
        }
        assertEquals(4, queue.regionEntryCount(MotionRegionQueue.REGION_LOWER));
        queue.tickTicks(1.0f);
        assertEquals(3, queue.regionEntryCount(MotionRegionQueue.REGION_LOWER));
    }

    @Test
    @DisplayName("Linear blend-in and fade-out completes in 16 ticks")
    void testBlendInAndOutOver16Ticks() {
        MotionRegionQueue queue = new MotionRegionQueue();
        SkeletonAnimationResource wlk = anim("wlk0", 41, 1.0f);
        SkeletonAnimationResource run = anim("run0", 21, 1.0f);

        queue.enqueue(MotionRegionQueue.REGION_LOWER, wlk, EnqueueOptions.status(1.0f, 16.0f, true));
        assertEquals(1.0f, queue.latestWeight(MotionRegionQueue.REGION_LOWER), 1e-4f);

        queue.tickTicks(16.0f);
        queue.enqueue(MotionRegionQueue.REGION_LOWER, run, EnqueueOptions.status(1.0f, 16.0f, true));
        queue.tickTicks(8.0f);
        assertEquals(2, queue.regionEntryCount(MotionRegionQueue.REGION_LOWER));
        assertEquals(0.5f, queue.latestWeight(MotionRegionQueue.REGION_LOWER), 1e-4f);

        queue.tickTicks(8.0f);
        assertEquals(1, queue.regionEntryCount(MotionRegionQueue.REGION_LOWER));
        assertEquals(1.0f, queue.latestWeight(MotionRegionQueue.REGION_LOWER), 1e-4f);
    }

    @Test
    @DisplayName("Snapshot orders body regions 4..0 before overlay regions 5..6 and keeps overlay independent of legs")
    void testRegionPriorityAndOverlayOnTopOfRunning() {
        MotionRegionQueue queue = new MotionRegionQueue();
        SkeletonAnimationResource runLower = anim("run0", 21, 1.0f);
        SkeletonAnimationResource runUpper = anim("run1", 21, 1.0f);
        SkeletonAnimationResource runSkirt = anim("run2", 21, 1.0f);
        SkeletonAnimationResource drawOverlay = anim("ina1", 11, 1.0f);

        queue.enqueueMotion(
                Map.of(0, runLower, 1, runUpper, 2, runSkirt),
                MotionRegionQueue.REGION_LOWER,
                EnqueueOptions.status(1.0f, 16.0f, false)
        );
        queue.enqueueMotion(
                Map.of(1, drawOverlay),
                MotionRegionQueue.REGION_OVERLAY,
                EnqueueOptions.oneShot(1.0f, 4.0f, 4.0f)
        );

        queue.tickTicks(4.0f);
        PoseSnapshot snap = queue.snapshot();
        List<Layer> layers = snap.layers();
        assertEquals(4, layers.size());
        assertEquals(2, layers.get(0).region());
        assertEquals(1, layers.get(1).region());
        assertEquals(0, layers.get(2).region());
        assertEquals(5, layers.get(3).region());
        assertEquals(1.0f, snap.overlayWeight5(), 1e-4f);

        // Advance tick-by-tick past one-shot duration (20 ticks) + outLen (4 ticks) so overlay fades out
        for (int i = 0; i < 25; i++) {
            queue.tickTicks(1.0f);
        }
        assertEquals(0, queue.regionEntryCount(MotionRegionQueue.REGION_OVERLAY));
        assertEquals(1, queue.regionEntryCount(MotionRegionQueue.REGION_LOWER));
    }
}

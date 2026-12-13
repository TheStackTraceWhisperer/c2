package com.ffxi.viewer;

import com.ffxi.model.AnimationKeyFrame;
import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.viewer.MotionLayerBlender.JointSample;
import com.ffxi.viewer.MotionRegionQueue.EnqueueOptions;
import com.ffxi.viewer.MotionRegionQueue.PoseSnapshot;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MotionLayerBlenderTest {

    private static SkeletonAnimationResource singleJointAnim(String id, int jointIndex, float tx) {
        List<AnimationKeyFrame> frames = List.of(
                new AnimationKeyFrame(0, 0, 0, 1, tx, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, tx, 0, 0, 1, 1, 1)
        );
        return new SkeletonAnimationResource(
                id, "S2B_SkeletonAnimation", 0, 0x80, 0x70,
                0, 1, 2, 1.0f, 0,
                List.of(new JointAnimation(jointIndex, frames))
        );
    }

    @Test
    @DisplayName("Higher body region owns its animated joint while lower region still drives unowned joints")
    void testHigherBodyRegionOwnsBone() {
        MotionRegionQueue queue = new MotionRegionQueue();
        queue.enqueueMotion(
                Map.of(
                        0, singleJointAnim("wlk0", 0, 1.0f),
                        1, singleJointAnim("wlk1", 1, 5.0f),
                        2, singleJointAnim("wlk2", 38, 9.0f)
                ),
                MotionRegionQueue.REGION_LOWER,
                EnqueueOptions.status(1.0f, 1.0f, false)
        );

        MotionLayerBlender blender = new MotionLayerBlender();
        PoseSnapshot snap = queue.snapshot();

        assertEquals(1.0f, blender.sampleJoint(0, snap).translation().x, 1e-4f);
        assertEquals(5.0f, blender.sampleJoint(1, snap).translation().x, 1e-4f);
        assertEquals(9.0f, blender.sampleJoint(38, snap).translation().x, 1e-4f);
        assertNull(blender.sampleJoint(2, snap));
    }

    @Test
    @DisplayName("Overlay region blends over active body joint by overlay weight")
    void testOverlayBlendsOverBodyJoint() {
        MotionRegionQueue queue = new MotionRegionQueue();
        queue.enqueue(MotionRegionQueue.REGION_LOWER, singleJointAnim("run0", 1, 2.0f), EnqueueOptions.status(1.0f, 1.0f, false));
        queue.enqueue(MotionRegionQueue.REGION_OVERLAY, singleJointAnim("dfi1", 1, 10.0f), EnqueueOptions.oneShot(1.0f, 4.0f, 4.0f));

        MotionLayerBlender blender = new MotionLayerBlender();
        // First entry in overlay stands at full weight immediately (10.0)
        assertEquals(10.0f, blender.sampleJoint(1, queue.snapshot()).translation().x, 1e-4f);

        // Advance 2 ticks to finish 2-frame one-shot (1 loop frame / 0.5 frames per tick = 2 ticks),
        // then 2 ticks into the 4-tick endFade -> overlayWeight = 0.5 -> lerp(2.0, 10.0, 0.5) = 6.0
        for (int i = 0; i < 4; i++) {
            queue.tickTicks(1.0f);
        }
        JointSample sample = blender.sampleJoint(1, queue.snapshot());
        assertNotNull(sample);
        assertEquals(6.0f, sample.translation().x, 1e-4f);
    }

    @Test
    @DisplayName("Zero-allocation sampleJointInto matches sampleJoint across body priority and overlays")
    void testSampleJointIntoMatchesSampleJoint() {
        MotionRegionQueue queue = new MotionRegionQueue();
        queue.enqueueMotion(
                Map.of(
                        0, singleJointAnim("wlk0", 0, 1.5f),
                        1, singleJointAnim("wlk1", 1, 3.0f)
                ),
                MotionRegionQueue.REGION_LOWER,
                EnqueueOptions.status(1.0f, 1.0f, false)
        );
        queue.enqueue(MotionRegionQueue.REGION_OVERLAY, singleJointAnim("dfi1", 1, 9.0f),
                EnqueueOptions.oneShot(1.0f, 4.0f, 4.0f));
        for (int i = 0; i < 4; i++) {
            queue.tickTicks(1.0f);
        }

        MotionLayerBlender blender = new MotionLayerBlender();
        PoseSnapshot snap = queue.snapshot();
        JointAnimation[][] tables = blender.prepareLayerTables(snap);
        Quaternionf outRot = new Quaternionf();
        Vector3f outTrans = new Vector3f();
        Vector3f outScale = new Vector3f();

        assertTrue(blender.sampleJointInto(0, snap, tables, outRot, outTrans, outScale));
        JointSample expected0 = blender.sampleJoint(0, snap);
        assertEquals(expected0.translation().x, outTrans.x, 1e-5f);
        assertEquals(expected0.rotation().w, outRot.w, 1e-5f);
        assertEquals(expected0.scale().x, outScale.x, 1e-5f);

        assertTrue(blender.sampleJointInto(1, snap, tables, outRot, outTrans, outScale));
        JointSample expected1 = blender.sampleJoint(1, snap);
        assertEquals(expected1.translation().x, outTrans.x, 1e-5f);
        assertEquals(expected1.rotation().w, outRot.w, 1e-5f);
        assertEquals(expected1.scale().x, outScale.x, 1e-5f);

        assertFalse(blender.sampleJointInto(5, snap, tables, outRot, outTrans, outScale));
    }
}

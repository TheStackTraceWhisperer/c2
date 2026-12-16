package catalyst.client.engine.animation;

import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.Quat4f;
import catalyst.dat.model.Vec3f;
import catalyst.client.engine.animation.AnimationTransitionQueue.TransitionClip;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AnimationTransitionQueueTest {

    private static CharacterAnimator dummyAnimator() {
        SkeletonResource skeleton = new SkeletonResource(
                "skel", "S29_Skeleton", 0, 0x40, 0x30,
                0, 0, 1, 0, 0, 0,
                List.of(new SkeletonJoint(0, 255, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0))),
                List.of(),
                List.of()
        );
        return new CharacterAnimator(skeleton, null, null);
    }

    @Test
    @DisplayName("enqueue chains exit and enter transitions and carries overflow time across clips")
    void testEnqueueAndAdvanceWithOverflow() {
        AnimationTransitionQueue queue = new AnimationTransitionQueue();
        CharacterAnimator anim = dummyAnimator();

        Map<AnimationState, TransitionClip> exits = new EnumMap<>(AnimationState.class);
        exits.put(AnimationState.REST, new TransitionClip("rx2", "Stand Up (Rest)", anim, 0.5f));

        Map<AnimationState, TransitionClip> enters = new EnumMap<>(AnimationState.class);
        enters.put(AnimationState.SIT, new TransitionClip("si0", "Sit Down", anim, 0.8f));

        queue.enqueue(AnimationState.REST, AnimationState.SIT, exits, enters);
        assertTrue(queue.isPlaying());
        assertEquals("rx2", queue.activeClipId());
        assertEquals("Stand Up (Rest)", queue.activeDisplayName());
        assertEquals(0.5f, queue.activeDurationSeconds(), 1e-5f);

        // Advance past rx2 (0.5s) by 0.2s -> should carry 0.2s into si0
        assertFalse(queue.advance(0.7));
        assertTrue(queue.isPlaying());
        assertEquals("si0", queue.activeClipId());
        assertEquals(0.2, queue.time(), 1e-5);

        // Advance past remaining 0.6s of si0 -> finished
        assertTrue(queue.advance(0.65));
        assertFalse(queue.isPlaying());
        assertNull(queue.activeClipId());
        assertEquals(0.0, queue.time(), 1e-5);
    }

    @Test
    @DisplayName("setTime clamps within active transition duration and clear resets queue")
    void testSetTimeAndClear() {
        AnimationTransitionQueue queue = new AnimationTransitionQueue();
        TransitionClip clip = new TransitionClip("ind", "Draw Weapon", dummyAnimator(), 1.0f);

        queue.setSingle(clip);
        assertTrue(queue.isPlaying());

        queue.setTime(2.5);
        assertEquals(1.0, queue.time(), 1e-5);

        queue.setTime(-1.0);
        assertEquals(0.0, queue.time(), 1e-5);

        queue.clear();
        assertFalse(queue.isPlaying());
        assertNull(queue.activeClipId());
        assertNull(queue.computeActivePoseMatrices());
        assertTrue(queue.advance(0.1));
    }
}

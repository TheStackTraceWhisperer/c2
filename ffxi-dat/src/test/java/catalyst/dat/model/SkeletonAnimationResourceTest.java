package catalyst.dat.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SkeletonAnimationResourceTest {

    @Test
    @DisplayName("effectiveFrameCount takes max of header frameCount and longest joint track")
    void testEffectiveFrameCountUsesMaxTrackLength() {
        List<AnimationKeyFrame> shortTrack = List.of(
                new AnimationKeyFrame(0, 0, 0, 1, 0, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, 1, 0, 0, 1, 1, 1)
        );
        List<AnimationKeyFrame> longerTrack = List.of(
                new AnimationKeyFrame(0, 0, 0, 1, 0, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, 1, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, 2, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, 3, 0, 0, 1, 1, 1),
                new AnimationKeyFrame(0, 0, 0, 1, 4, 0, 0, 1, 1, 1)
        );

        SkeletonAnimationResource headerLarger = new SkeletonAnimationResource(
                "wlk0", "S2B_SkeletonAnimation", 0, 0x80, 0x70, 0, 1, 12, 1.0f, 0,
                List.of(new JointAnimation(0, shortTrack))
        );
        assertEquals(12, headerLarger.effectiveFrameCount());

        SkeletonAnimationResource trackLarger = new SkeletonAnimationResource(
                "run0", "S2B_SkeletonAnimation", 0, 0x80, 0x70, 0, 2, 3, 1.0f, 0,
                List.of(new JointAnimation(0, shortTrack), new JointAnimation(1, longerTrack))
        );
        assertEquals(5, trackLarger.effectiveFrameCount());

        SkeletonAnimationResource emptyTracks = new SkeletonAnimationResource(
                "empty", "S2B_SkeletonAnimation", 0, 0x80, 0x70, 0, 0, 0, 1.0f, 0, null
        );
        assertEquals(0, emptyTracks.effectiveFrameCount());
    }
}

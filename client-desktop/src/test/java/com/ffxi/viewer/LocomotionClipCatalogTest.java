package com.ffxi.viewer;

import com.ffxi.model.AnimationKeyFrame;
import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocomotionClipCatalogTest {

    private static SkeletonAnimationResource anim(String id, int jointIndex, int frameCount) {
        List<AnimationKeyFrame> frames = java.util.Collections.nCopies(
                frameCount, new AnimationKeyFrame(0, 0, 0, 1, 0, 0, 0, 1, 1, 1));
        return new SkeletonAnimationResource(
                id, "S2B_SkeletonAnimation", 0, 0x80, 0x70,
                0, 1, frameCount, 1.0f, 0,
                List.of(new JointAnimation(jointIndex, frames))
        );
    }

    @Test
    @DisplayName("Ingests *0 lower, *1 upper, *2 skirt, and *3..*6 region suffixes into region-indexed map")
    void testMultiRegionIngestion() {
        List<SkeletonAnimationResource> slot0 = List.of(anim("wlk0", 0, 31));
        List<SkeletonAnimationResource> slot1 = List.of(
                anim("wlk1", 1, 31),
                anim("wlk2", 38, 31),
                anim("wlk4", 20, 31)
        );
        List<SkeletonAnimationResource> extra = List.of(
                anim("bow0", 0, 31),
                anim("bow2", 38, 61)
        );

        List<AnimationClipEntry> clips = LocomotionClipCatalog.buildAvailableClips(slot0, slot1, extra);
        assertEquals(2, clips.size());

        AnimationClipEntry walk = clips.stream().filter(c -> c.clipId().equals("wlk")).findFirst().orElseThrow();
        assertNotNull(walk.lower());
        assertNotNull(walk.upper());
        assertNotNull(walk.region(2));
        assertNotNull(walk.region(4));
        assertEquals(4, walk.regions().size());

        AnimationClipEntry bow = clips.stream().filter(c -> c.clipId().equals("bow")).findFirst().orElseThrow();
        assertNotNull(bow.region(0));
        assertNull(bow.region(1));
        assertNotNull(bow.region(2));
        assertEquals(2.0f, bow.durationSeconds(), 1e-4f);
    }
}

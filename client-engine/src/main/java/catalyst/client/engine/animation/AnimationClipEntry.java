package catalyst.client.engine.animation;

import catalyst.dat.model.SkeletonAnimationResource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Catalog entry describing a multi-region FFXI animation clip.
 */
public record AnimationClipEntry(
        String clipId,
        String displayName,
        ClipCategory category,
        SkeletonAnimationResource lower,
        SkeletonAnimationResource upper,
        float durationSeconds,
        Map<Integer, SkeletonAnimationResource> regions
) {
    public AnimationClipEntry {
        regions = (regions == null || regions.isEmpty())
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(regions));
    }

    public AnimationClipEntry(
            String clipId,
            String displayName,
            ClipCategory category,
            SkeletonAnimationResource lower,
            SkeletonAnimationResource upper,
            float durationSeconds
    ) {
        this(clipId, displayName, category, lower, upper, durationSeconds, defaultRegions(lower, upper));
    }

    public SkeletonAnimationResource region(int regionIndex) {
        return regions.get(regionIndex);
    }

    private static Map<Integer, SkeletonAnimationResource> defaultRegions(
            SkeletonAnimationResource lower,
            SkeletonAnimationResource upper
    ) {
        Map<Integer, SkeletonAnimationResource> map = new LinkedHashMap<>();
        if (lower != null) {
            map.put(0, lower);
        }
        if (upper != null) {
            map.put(1, upper);
        }
        return map;
    }
}

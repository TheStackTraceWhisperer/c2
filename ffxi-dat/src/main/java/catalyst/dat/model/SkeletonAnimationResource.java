package catalyst.dat.model;

import java.util.List;

public record SkeletonAnimationResource(
        String sectionId,
        String sectionType,
        int sectionStart,
        int sectionSize,
        int payloadSize,
        int unknownHeaderValue,
        int jointCount,
        int frameCount,
        float keyFrameDuration,
        int keyFrameTableOffset,
        List<JointAnimation> jointAnimations
) implements ResourceNode {
    public SkeletonAnimationResource {
        jointAnimations = List.copyOf(jointAnimations != null ? jointAnimations : List.of());
    }

    /**
     * Returns the playable frame count across the header and every per-joint keyframe track.
     *
     * <p>Some retail FFXI DATs store more keyframes in a {@link JointAnimation} track than the
     * header's {@code frameCount} field advertises, so callers use the maximum across both.
     */
    public int effectiveFrameCount() {
        int maxFrames = frameCount;
        for (JointAnimation ja : jointAnimations) {
            if (ja != null && ja.frames().size() > maxFrames) {
                maxFrames = ja.frames().size();
            }
        }
        return maxFrames;
    }
}

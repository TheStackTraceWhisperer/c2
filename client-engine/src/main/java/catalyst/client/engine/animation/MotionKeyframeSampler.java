package catalyst.client.engine.animation;

import catalyst.dat.model.AnimationKeyFrame;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * Package-private zero-allocation keyframe interpolation and blending helpers
 * for {@link MotionLayerBlender}.
 */
final class MotionKeyframeSampler {

    private MotionKeyframeSampler() {
    }

    static void sampleKeyFramesInto(
            List<AnimationKeyFrame> frames,
            float frameValue,
            Quaternionf outRot,
            Quaternionf scratchTargetRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        if (frames.size() == 1) {
            copyFromKeyFrame(frames.getFirst(), outRot, outTrans, outScale);
            return;
        }
        int loopPeriod = frames.size() - 1;
        float wrapped = frameValue % loopPeriod;
        if (wrapped < 0.0f) {
            wrapped += loopPeriod;
        }
        int lowerIdx = (int) Math.floor(wrapped);
        int upperIdx = (lowerIdx + 1) % loopPeriod;
        float alpha = wrapped - lowerIdx;
        interpolateKeyFramesInto(
                frames.get(lowerIdx), frames.get(upperIdx), alpha, outRot, scratchTargetRot, outTrans, outScale);
    }

    static void copyFromKeyFrame(
            AnimationKeyFrame frame,
            Quaternionf outRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        outRot.set(frame.rx(), frame.ry(), frame.rz(), frame.rw()).normalize();
        outTrans.set(frame.tx(), frame.ty(), frame.tz());
        outScale.set(frame.sx(), frame.sy(), frame.sz());
    }

    static void interpolateKeyFramesInto(
            AnimationKeyFrame a,
            AnimationKeyFrame b,
            float alpha,
            Quaternionf outRot,
            Quaternionf scratchTargetRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        outRot.set(a.rx(), a.ry(), a.rz(), a.rw()).normalize();
        scratchTargetRot.set(b.rx(), b.ry(), b.rz(), b.rw()).normalize();
        outRot.slerp(scratchTargetRot, alpha);
        outTrans.set(lerp(a.tx(), b.tx(), alpha), lerp(a.ty(), b.ty(), alpha), lerp(a.tz(), b.tz(), alpha));
        outScale.set(lerp(a.sx(), b.sx(), alpha), lerp(a.sy(), b.sy(), alpha), lerp(a.sz(), b.sz(), alpha));
    }

    static void blendInto(
            Quaternionf accumRot,
            Vector3f accumTrans,
            Vector3f accumScale,
            Quaternionf sampleRot,
            Vector3f sampleTrans,
            Vector3f sampleScale,
            float alpha
    ) {
        float t = Math.clamp(alpha, 0.0f, 1.0f);
        accumRot.slerp(sampleRot, t);
        accumTrans.lerp(sampleTrans, t);
        accumScale.lerp(sampleScale, t);
    }

    private static float lerp(float a, float b, float alpha) {
        return a + ((b - a) * alpha);
    }
}

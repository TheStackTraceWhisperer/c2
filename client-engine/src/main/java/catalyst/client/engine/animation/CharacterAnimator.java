package catalyst.client.engine.animation;

import catalyst.dat.model.AnimationKeyFrame;
import catalyst.dat.model.JointAnimation;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.SkeletonResource;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mirrors the reference XIM SkeletonInstance.updateCurrentJointTransform algorithm exactly.
 *
 * Key points from the reference (SkeletonInstance.kt):
 *  1. Each joint's local pose is bind-pose + animation delta (additive, not replace).
 *     translation += anim.translation
 *     rotation    = anim.rotation * bindRotation   (pre-multiply)
 *  2. For joint 0 (root): the combined translation is put through rotate270()
 *     which is: x' = -z, z' = x  (a 90° CCW rotation in the XZ plane).
 *  3. The parent chain accumulates a DECOMPOSED (R, T, S) triple, NOT a single matrix.
 *     childT = parentT + parentR * (parentS ⊗ localT)
 *     childS = parentS ⊗ localS
 *     childR = parentR * localR
 *  4. The per-joint output matrix is built as:  R  then  translateDirect(T)  then  scale(S)
 *     which in column-major is: M = R * T_mat * S_mat
 *     i.e. identity -> copyFrom(R) -> add T directly to column-3 -> scale columns.
 */
public final class CharacterAnimator {
    private final SkeletonResource skeleton;
    private final SkeletonAnimationResource lowerBodyAnimation;
    private final SkeletonAnimationResource upperBodyAnimation;
    private final Map<Integer, JointAnimation> lowerBodyByJoint;
    private final Map<Integer, JointAnimation> upperBodyByJoint;
    private final MotionLayerBlender layerBlender = new MotionLayerBlender();
    private final AnimatorPoseWorkspace workspace = new AnimatorPoseWorkspace();

    public CharacterAnimator(
            SkeletonResource skeleton,
            SkeletonAnimationResource lowerBodyAnimation,
            SkeletonAnimationResource upperBodyAnimation
    ) {
        this.skeleton = skeleton;
        this.lowerBodyAnimation = lowerBodyAnimation;
        this.upperBodyAnimation = upperBodyAnimation;
        this.lowerBodyByJoint = indexByJoint(lowerBodyAnimation);
        this.upperBodyByJoint = indexByJoint(upperBodyAnimation);
    }

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    public Matrix4f[] computeTPoseMatrices() {
        return computePoseMatrices(-1.0);   // negative time → no animation data sampled
    }

    /**
     * Compute the world-space joint matrices for a given playback time (looping).
     * Mirrors SkeletonInstance.animate() / updateCurrentJointTransform().
     */
    public Matrix4f[] computePoseMatrices(double elapsedSeconds) {
        return computePoseMatrices(elapsedSeconds, true);
    }

    /**
     * Compute the world-space joint matrices for a given playback time, either looping
     * ({@code looping == true}) or clamped at the final keyframe ({@code looping == false})
     * for one-shot transition animations.
     */
    public Matrix4f[] computePoseMatrices(double elapsedSeconds, boolean looping) {
        if (elapsedSeconds < 0.0) {
            return computePoseMatricesInternal(j -> null);
        }
        return computePoseMatricesInternal(j -> sampleJointFrame(j, elapsedSeconds, looping));
    }

    /**
     * Compute blended world-space joint matrices between this animator and another animator.
     * blendFactor: 0.0 = 100% this animator, 1.0 = 100% other animator.
     */
    public Matrix4f[] computeBlendedPoseMatrices(CharacterAnimator other, double thisTime, double otherTime, float blendFactor) {
        float alpha = Math.max(0.0f, Math.min(1.0f, blendFactor));
        return computePoseMatricesInternal(jointIndex -> {
            InterpolatedFrame f0 = sampleJointFrame(jointIndex, thisTime);
            InterpolatedFrame f1 = other != null ? other.sampleJointFrame(jointIndex, otherTime) : null;
            if (f0 == null && f1 == null) return null;
            if (f0 == null) return f1;
            if (f1 == null) return f0;
            return InterpolatedFrame.interpolate(f0, f1, alpha);
        });
    }

    /**
     * Computes world-space joint matrices by compositing a multi-region {@link MotionRegionQueue.PoseSnapshot}
     * through {@link MotionLayerBlender}, preserving FFXI bind-pose additive math and root {@code rotate270()}.
     */
    public Matrix4f[] computePoseMatrices(MotionRegionQueue.PoseSnapshot snapshot) {
        return computePoseMatrices(snapshot, layerBlender);
    }

    /**
     * Computes world-space joint matrices from {@code snapshot} using the supplied {@link MotionLayerBlender}.
     */
    public Matrix4f[] computePoseMatrices(MotionRegionQueue.PoseSnapshot snapshot, MotionLayerBlender blender) {
        if (snapshot == null || snapshot.layers().isEmpty() || blender == null) {
            return computeTPoseMatrices();
        }
        List<SkeletonJoint> joints = skeleton.joints();
        int n = joints.size();
        workspace.ensureCapacity(n);
        JointAnimation[][] layerTables = blender.prepareLayerTables(snapshot);
        Matrix4f[] result = new Matrix4f[n];
        for (int i = 0; i < n; i++) {
            result[i] = new Matrix4f();
            boolean animated = blender.sampleJointInto(
                    i, snapshot, layerTables,
                    workspace.sampleRot, workspace.sampleTrans, workspace.sampleScale);
            workspace.stepJoint(
                    joints.get(i), i, animated,
                    workspace.sampleRot, workspace.sampleTrans, workspace.sampleScale, result[i]);
        }
        return result;
    }

    @FunctionalInterface
    private interface JointFrameSampler {
        InterpolatedFrame sample(int jointIndex);
    }

    private Matrix4f[] computePoseMatricesInternal(JointFrameSampler sampler) {
        List<SkeletonJoint> joints = skeleton.joints();
        int n = joints.size();
        workspace.ensureCapacity(n);
        Matrix4f[] result = new Matrix4f[n];
        for (int i = 0; i < n; i++) {
            result[i] = new Matrix4f();
            InterpolatedFrame frame = sampler.sample(i);
            boolean animated = frame != null;
            workspace.stepJoint(
                    joints.get(i), i, animated,
                    animated ? frame.rotation() : null,
                    animated ? frame.translation() : null,
                    animated ? frame.scale() : null,
                    result[i]);
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Animation sampling
    // -------------------------------------------------------------------------

    private static Map<Integer, JointAnimation> indexByJoint(SkeletonAnimationResource animation) {
        Map<Integer, JointAnimation> byJoint = new HashMap<>();
        if (animation == null) {
            return byJoint;
        }
        for (JointAnimation jointAnimation : animation.jointAnimations()) {
            byJoint.put(jointAnimation.jointIndex(), jointAnimation);
        }
        return byJoint;
    }

    private InterpolatedFrame sampleJointFrame(int jointIndex, double elapsedSeconds) {
        return sampleJointFrame(jointIndex, elapsedSeconds, true);
    }

    private InterpolatedFrame sampleJointFrame(int jointIndex, double elapsedSeconds, boolean looping) {
        // Upper body takes priority over lower body (mirrors slot ordering in reference)
        InterpolatedFrame upper = sampleJointFrame(upperBodyAnimation, upperBodyByJoint.get(jointIndex), elapsedSeconds, looping);
        if (upper != null) {
            return upper;
        }
        return sampleJointFrame(lowerBodyAnimation, lowerBodyByJoint.get(jointIndex), elapsedSeconds, looping);
    }

    private static InterpolatedFrame sampleJointFrame(
            SkeletonAnimationResource animation,
            JointAnimation jointAnimation,
            double elapsedSeconds,
            boolean looping
    ) {
        if (animation == null || jointAnimation == null || jointAnimation.frames().isEmpty()) {
            return null;
        }

        List<AnimationKeyFrame> frames = jointAnimation.frames();
        if (frames.size() == 1 || animation.keyFrameDuration() <= 0.0f) {
            return InterpolatedFrame.from(frames.getFirst());
        }

        int count = frames.size();
        double frameValue = elapsedSeconds * 30.0 * animation.keyFrameDuration();

        if (!looping) {
            double clampedFrame = Math.max(0.0, Math.min(count - 1, frameValue));
            int lowerIndex = Math.min(count - 1, (int) Math.floor(clampedFrame));
            int upperIndex = Math.min(count - 1, lowerIndex + 1);
            float alpha = (float) (clampedFrame - lowerIndex);
            return InterpolatedFrame.interpolate(frames.get(lowerIndex), frames.get(upperIndex), alpha);
        }

        // Smooth looping: loop over frameCount - 1 (since the final frame is typically a duplicate of the first frame in FFXI),
        // and interpolate directly from the last unique frame back to frame 0.
        double loopPeriod = count > 1 ? count - 1 : 1;
        double wrappedFrame = frameValue % loopPeriod;
        if (wrappedFrame < 0.0) {
            wrappedFrame += loopPeriod;
        }

        int lowerIndex = (int) Math.floor(wrappedFrame);
        int upperIndex = (lowerIndex + 1) % (int) loopPeriod;
        float alpha = (float) (wrappedFrame - lowerIndex);

        AnimationKeyFrame lower = frames.get(lowerIndex);
        AnimationKeyFrame upper = frames.get(upperIndex);
        return InterpolatedFrame.interpolate(lower, upper, alpha);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private record InterpolatedFrame(Quaternionf rotation, Vector3f translation, Vector3f scale) {
        private static InterpolatedFrame from(AnimationKeyFrame frame) {
            return new InterpolatedFrame(
                    new Quaternionf(frame.rx(), frame.ry(), frame.rz(), frame.rw()).normalize(),
                    new Vector3f(frame.tx(), frame.ty(), frame.tz()),
                    new Vector3f(frame.sx(), frame.sy(), frame.sz())
            );
        }

        private static InterpolatedFrame interpolate(AnimationKeyFrame a, AnimationKeyFrame b, float alpha) {
            Quaternionf rotation = new Quaternionf(a.rx(), a.ry(), a.rz(), a.rw())
                    .normalize()
                    .slerp(new Quaternionf(b.rx(), b.ry(), b.rz(), b.rw()).normalize(), alpha);
            Vector3f translation = new Vector3f(
                    lerp(a.tx(), b.tx(), alpha),
                    lerp(a.ty(), b.ty(), alpha),
                    lerp(a.tz(), b.tz(), alpha)
            );
            Vector3f scale = new Vector3f(
                    lerp(a.sx(), b.sx(), alpha),
                    lerp(a.sy(), b.sy(), alpha),
                    lerp(a.sz(), b.sz(), alpha)
            );
            return new InterpolatedFrame(rotation, translation, scale);
        }

        private static InterpolatedFrame interpolate(InterpolatedFrame a, InterpolatedFrame b, float alpha) {
            Quaternionf rotation = new Quaternionf(a.rotation).slerp(b.rotation, alpha);
            Vector3f translation = new Vector3f(
                    lerp(a.translation.x, b.translation.x, alpha),
                    lerp(a.translation.y, b.translation.y, alpha),
                    lerp(a.translation.z, b.translation.z, alpha)
            );
            Vector3f scale = new Vector3f(
                    lerp(a.scale.x, b.scale.x, alpha),
                    lerp(a.scale.y, b.scale.y, alpha),
                    lerp(a.scale.z, b.scale.z, alpha)
            );
            return new InterpolatedFrame(rotation, translation, scale);
        }

        private static float lerp(float a, float b, float alpha) {
            return a + ((b - a) * alpha);
        }
    }
}

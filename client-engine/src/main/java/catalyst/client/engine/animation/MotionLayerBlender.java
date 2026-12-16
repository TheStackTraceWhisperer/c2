package catalyst.client.engine.animation;

import catalyst.dat.model.JointAnimation;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.client.engine.animation.MotionRegionQueue.Layer;
import catalyst.client.engine.animation.MotionRegionQueue.PoseSnapshot;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Composites per-joint local animation deltas (rotation, translation, scale)
 * across active entries within each region and across body regions {@code 0..4}
 * plus overlay regions {@code 5..6}.
 */
public final class MotionLayerBlender {

    private static final JointAnimation[] EMPTY_JOINTS = new JointAnimation[0];

    public record JointSample(Quaternionf rotation, Vector3f translation, Vector3f scale) {
        public static JointSample identity() {
            return new JointSample(new Quaternionf(), new Vector3f(), new Vector3f(1.0f, 1.0f, 1.0f));
        }

        public static JointSample interpolate(JointSample a, JointSample b, float alpha) {
            float t = Math.clamp(alpha, 0.0f, 1.0f);
            Quaternionf rot = new Quaternionf(a.rotation).slerp(b.rotation, t);
            Vector3f trans = new Vector3f(a.translation).lerp(b.translation, t);
            Vector3f scl = new Vector3f(a.scale).lerp(b.scale, t);
            return new JointSample(rot, trans, scl);
        }
    }

    private final Map<SkeletonAnimationResource, JointAnimation[]> jointIndexCache =
            new IdentityHashMap<>();
    private final LayerScratch scratch = new LayerScratch();

    /**
     * Resolves flat per-joint lookup tables for every layer in {@code snapshot} once per pose.
     */
    JointAnimation[][] prepareLayerTables(PoseSnapshot snapshot) {
        if (snapshot == null || snapshot.layers().isEmpty()) {
            return new JointAnimation[0][];
        }
        List<Layer> layers = snapshot.layers();
        JointAnimation[][] tables = new JointAnimation[layers.size()][];
        for (int i = 0; i < layers.size(); i++) {
            SkeletonAnimationResource anim = layers.get(i).animation();
            tables[i] = anim != null ? indexJoints(anim) : null;
        }
        return tables;
    }

    /**
     * Composites the animation delta for {@code jointIndex} across all layers in {@code snapshot}.
     * Returns {@code null} when no active layer animates this joint.
     */
    public JointSample sampleJoint(int jointIndex, PoseSnapshot snapshot) {
        if (snapshot == null || snapshot.layers().isEmpty() || jointIndex < 0) {
            return null;
        }
        Quaternionf rot = new Quaternionf();
        Vector3f trans = new Vector3f();
        Vector3f scl = new Vector3f(1.0f, 1.0f, 1.0f);
        JointAnimation[][] tables = prepareLayerTables(snapshot);
        if (!sampleJointInto(jointIndex, snapshot, tables, rot, trans, scl)) {
            return null;
        }
        return new JointSample(rot, trans, scl);
    }

    /**
     * Zero-allocation per-joint sampling into caller-owned output vectors.
     * Returns {@code true} if at least one active layer animates {@code jointIndex}.
     */
    boolean sampleJointInto(
            int jointIndex,
            PoseSnapshot snapshot,
            JointAnimation[][] layerTables,
            Quaternionf outRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        if (snapshot == null || snapshot.layers().isEmpty() || jointIndex < 0) {
            return false;
        }
        boolean hasBody = sampleBodyRegionsInto(jointIndex, snapshot.layers(), layerTables, outRot, outTrans, outScale);
        boolean hasOv5 = applyOverlayRegionInto(
                jointIndex, hasBody, snapshot, layerTables, MotionRegion.OVERLAY,
                outRot, outTrans, outScale);
        boolean hasOv6 = applyOverlayRegionInto(
                jointIndex, hasBody || hasOv5, snapshot, layerTables, MotionRegion.OVERLAY_TALK,
                outRot, outTrans, outScale);
        return hasBody || hasOv5 || hasOv6;
    }

    private boolean sampleBodyRegionsInto(
            int jointIndex,
            List<Layer> layers,
            JointAnimation[][] layerTables,
            Quaternionf outRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        MotionRegion owningRegion = null;
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            if (layer.region().isOverlay()) {
                continue;
            }
            if (owningRegion != null && layer.region() != owningRegion) {
                break;
            }
            if (!sampleLayerInto(layer, layerTables[i], jointIndex)) {
                continue;
            }
            if (owningRegion == null) {
                owningRegion = layer.region();
                scratch.copySampleTo(outRot, outTrans, outScale);
            } else {
                MotionKeyframeSampler.blendInto(outRot, outTrans, outScale,
                        scratch.sampleRot, scratch.sampleTrans, scratch.sampleScale, layer.weight());
            }
        }
        return owningRegion != null;
    }

    private boolean applyOverlayRegionInto(
            int jointIndex,
            boolean hasBase,
            PoseSnapshot snapshot,
            JointAnimation[][] layerTables,
            MotionRegion overlayRegion,
            Quaternionf outRot,
            Vector3f outTrans,
            Vector3f outScale
    ) {
        float overlayWeight = snapshot.overlayWeight(overlayRegion);
        if (overlayWeight < 1e-4f) {
            return false;
        }
        if (!sampleSingleRegionInto(jointIndex, snapshot.layers(), layerTables, overlayRegion)) {
            return false;
        }
        if (!hasBase) {
            outRot.identity();
            outTrans.zero();
            outScale.set(1.0f, 1.0f, 1.0f);
        }
        MotionKeyframeSampler.blendInto(outRot, outTrans, outScale,
                scratch.overlayRot, scratch.overlayTrans, scratch.overlayScale, overlayWeight);
        return true;
    }

    private boolean sampleSingleRegionInto(
            int jointIndex,
            List<Layer> layers,
            JointAnimation[][] layerTables,
            MotionRegion targetRegion
    ) {
        boolean any = false;
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            if (layer.region() != targetRegion || !sampleLayerInto(layer, layerTables[i], jointIndex)) {
                continue;
            }
            if (!any) {
                scratch.copySampleTo(scratch.overlayRot, scratch.overlayTrans, scratch.overlayScale);
                any = true;
            } else {
                MotionKeyframeSampler.blendInto(scratch.overlayRot, scratch.overlayTrans, scratch.overlayScale,
                        scratch.sampleRot, scratch.sampleTrans, scratch.sampleScale, layer.weight());
            }
        }
        return any;
    }

    private boolean sampleLayerInto(Layer layer, JointAnimation[] table, int jointIndex) {
        if (table == null || jointIndex < 0 || jointIndex >= table.length) {
            return false;
        }
        JointAnimation ja = table[jointIndex];
        if (ja == null || ja.frames().isEmpty()) {
            return false;
        }
        MotionKeyframeSampler.sampleKeyFramesInto(
                ja.frames(), layer.frame(),
                scratch.sampleRot, scratch.targetRot, scratch.sampleTrans, scratch.sampleScale);
        return true;
    }

    private JointAnimation[] indexJoints(SkeletonAnimationResource anim) {
        JointAnimation[] cached = jointIndexCache.get(anim);
        if (cached != null) {
            return cached;
        }
        int maxIdx = -1;
        for (JointAnimation ja : anim.jointAnimations()) {
            if (ja.jointIndex() > maxIdx) {
                maxIdx = ja.jointIndex();
            }
        }
        JointAnimation[] table = maxIdx >= 0 ? new JointAnimation[maxIdx + 1] : EMPTY_JOINTS;
        for (JointAnimation ja : anim.jointAnimations()) {
            int idx = ja.jointIndex();
            if (idx >= 0) {
                table[idx] = ja;
            }
        }
        jointIndexCache.put(anim, table);
        return table;
    }

    private static final class LayerScratch {
        final Quaternionf sampleRot = new Quaternionf();
        final Vector3f sampleTrans = new Vector3f();
        final Vector3f sampleScale = new Vector3f();
        final Quaternionf overlayRot = new Quaternionf();
        final Vector3f overlayTrans = new Vector3f();
        final Vector3f overlayScale = new Vector3f();
        final Quaternionf targetRot = new Quaternionf();

        void copySampleTo(Quaternionf rot, Vector3f trans, Vector3f scale) {
            rot.set(sampleRot);
            trans.set(sampleTrans);
            scale.set(sampleScale);
        }
    }
}

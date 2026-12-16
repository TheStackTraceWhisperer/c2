package catalyst.client.engine.animation;

import catalyst.dat.model.Quat4f;
import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.Vec3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Package-private reusable per-animator forward-kinematics scratch workspace
 * avoiding per-frame vector/matrix heap allocations during pose computation.
 */
final class AnimatorPoseWorkspace {

    final Quaternionf sampleRot = new Quaternionf();
    final Vector3f sampleTrans = new Vector3f();
    final Vector3f sampleScale = new Vector3f();

    private final Vector3f localT = new Vector3f();
    private final Vector3f localS = new Vector3f();
    private final Quaternionf localR = new Quaternionf();
    private final Vector3f scratchVec = new Vector3f();
    private final Matrix4f scratchRotMat = new Matrix4f();

    private Vector3f[] worldT = new Vector3f[0];
    private Vector3f[] worldS = new Vector3f[0];
    private Matrix4f[] worldR = new Matrix4f[0];

    void ensureCapacity(int jointCount) {
        if (worldT.length >= jointCount) {
            return;
        }
        worldT = new Vector3f[jointCount];
        worldS = new Vector3f[jointCount];
        worldR = new Matrix4f[jointCount];
        for (int i = 0; i < jointCount; i++) {
            worldT[i] = new Vector3f();
            worldS[i] = new Vector3f(1f, 1f, 1f);
            worldR[i] = new Matrix4f();
        }
    }

    void stepJoint(
            SkeletonJoint joint,
            int jointIndex,
            boolean animated,
            Quaternionf animRot,
            Vector3f animTrans,
            Vector3f animScale,
            Matrix4f outMatrix
    ) {
        buildLocalTrs(joint, jointIndex, animated, animRot, animTrans, animScale);
        accumulateWorldTrs(joint.parentIndex(), jointIndex);
        writeOutputMatrix(outMatrix, worldR[jointIndex], worldT[jointIndex], worldS[jointIndex]);
    }

    private void buildLocalTrs(
            SkeletonJoint joint,
            int jointIndex,
            boolean animated,
            Quaternionf animRot,
            Vector3f animTrans,
            Vector3f animScale
    ) {
        Vec3f bt = joint.translation();
        localT.set(bt != null ? bt.x() : 0f, bt != null ? bt.y() : 0f, bt != null ? bt.z() : 0f);
        setQuaternion(joint.rotation(), localR);
        localS.set(1f, 1f, 1f);

        if (animated && animRot != null && animTrans != null && animScale != null) {
            localT.add(animTrans);
            localR.premul(animRot).normalize();
            if (jointIndex != 0) {
                localS.mul(animScale);
            }
        }
        // Root joint special-case: rotate270 on translation (x' = -z, z' = x)
        if (jointIndex == 0) {
            float tx = localT.x;
            localT.x = -localT.z;
            localT.z = tx;
        }
    }

    private void accumulateWorldTrs(int parentIdx, int i) {
        // Self-parented (e.g. root joint parentIndex=0) or forward-referenced parents start at identity/zero,
        // so only parents already computed in [0, i) contribute accumulated world transforms.
        boolean hasParent = parentIdx >= 0 && parentIdx < i && parentIdx != 255;
        scratchRotMat.rotation(localR);
        if (!hasParent) {
            worldT[i].set(localT);
            worldS[i].set(localS);
            worldR[i].set(scratchRotMat);
        } else {
            scratchVec.set(localT).mul(worldS[parentIdx]);
            worldR[parentIdx].transformPosition(scratchVec);
            worldT[i].set(worldT[parentIdx]).add(scratchVec);
            worldS[i].set(worldS[parentIdx]).mul(localS);
            worldR[parentIdx].mul(scratchRotMat, worldR[i]);
        }
    }

    private static void writeOutputMatrix(Matrix4f out, Matrix4f rot, Vector3f trans, Vector3f scale) {
        out.set(rot);
        out.m30(trans.x);
        out.m31(trans.y);
        out.m32(trans.z);
        out.m00(out.m00() * scale.x);
        out.m01(out.m01() * scale.y);
        out.m02(out.m02() * scale.z);
        out.m10(out.m10() * scale.x);
        out.m11(out.m11() * scale.y);
        out.m12(out.m12() * scale.z);
        out.m20(out.m20() * scale.x);
        out.m21(out.m21() * scale.y);
        out.m22(out.m22() * scale.z);
    }

    private static void setQuaternion(Quat4f quat, Quaternionf out) {
        if (quat == null) {
            out.identity();
            return;
        }
        out.set(quat.x(), quat.y(), quat.z(), quat.w()).normalize();
    }
}

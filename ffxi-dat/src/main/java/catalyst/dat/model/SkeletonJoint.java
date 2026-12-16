package catalyst.dat.model;

public record SkeletonJoint(
        int parentIndex,
        int padByte,
        Quat4f rotation,
        Vec3f translation
) {
}

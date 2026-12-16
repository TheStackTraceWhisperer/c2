package catalyst.sim.geometry;

import java.util.Objects;

/**
 * 3D collision triangle with surface normal, barrier flags, and terrain classification.
 */
public record CollisionTriangle(
        Vector3f v0,
        Vector3f v1,
        Vector3f v2,
        Vector3f normal,
        TriFlags flags,
        TerrainType terrainType
) {

    public CollisionTriangle {
        Objects.requireNonNull(v0, "v0 must not be null");
        Objects.requireNonNull(v1, "v1 must not be null");
        Objects.requireNonNull(v2, "v2 must not be null");
        Objects.requireNonNull(normal, "normal must not be null");
        Objects.requireNonNull(flags, "flags must not be null");
        Objects.requireNonNull(terrainType, "terrainType must not be null");
    }

    public float height() {
        float maxY = Math.max(v0.y(), Math.max(v1.y(), v2.y()));
        float minY = Math.min(v0.y(), Math.min(v1.y(), v2.y()));
        return maxY - minY;
    }

    public CollisionTriangle transform(Matrix4f toWorldSpace, Matrix3f invTransposeTransform) {
        return transform(toWorldSpace, invTransposeTransform, false);
    }

    public CollisionTriangle transform(Matrix4f toWorldSpace, Matrix3f invTransposeTransform, boolean mirrored) {
        Vector3f w0 = toWorldSpace.transform(v0);
        Vector3f w1 = toWorldSpace.transform(v1);
        Vector3f w2 = toWorldSpace.transform(v2);

        Vector3f wNormal = invTransposeTransform.transform(normal).normalize();

        boolean swapWinding;
        if (mirrored) {
            swapWinding = true;
        } else {
            Vector3f crossNormal = w1.sub(w0).cross(w2.sub(w0)).normalize();
            swapWinding = crossNormal.dot(wNormal) < 0f;
        }

        Vector3f newV1 = swapWinding ? w2 : w1;
        Vector3f newV2 = swapWinding ? w1 : w2;

        return new CollisionTriangle(w0, newV1, newV2, wNormal, flags, terrainType);
    }

    public static CollisionTriangle ofRaw(
            float v0x, float v0y, float v0z,
            float v1x, float v1y, float v1z,
            float v2x, float v2y, float v2z,
            float nx, float ny, float nz,
            int triFlags, int terrainIndex
    ) {
        return new CollisionTriangle(
                new Vector3f(v0x, v0y, v0z),
                new Vector3f(v1x, v1y, v1z),
                new Vector3f(v2x, v2y, v2z),
                new Vector3f(nx, ny, nz),
                new TriFlags(triFlags),
                TerrainType.fromIndex(terrainIndex)
        );
    }
}

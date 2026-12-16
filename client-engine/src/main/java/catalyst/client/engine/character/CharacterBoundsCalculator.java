package catalyst.client.engine.character;

import catalyst.dat.model.SkeletonMeshMesh;
import catalyst.dat.model.SkeletonMeshVertex;
import catalyst.dat.model.Vec3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;

/**
 * Package-private bounds calculator for skinned {@link SkeletonMeshMesh} lists.
 */
final class CharacterBoundsCalculator {

    record Bounds(Vector3f center, float radius, float feetOffsetY) {
    }

    private CharacterBoundsCalculator() {
    }

    static Bounds computeBounds(List<SkeletonMeshMesh> meshes, Matrix4f[] jointMatrices) {
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector4f accum = new Vector4f();
        Vector4f scratch = new Vector4f();

        for (SkeletonMeshMesh mesh : meshes) {
            for (SkeletonMeshVertex vertex : mesh.resolvedVertices()) {
                Vector3f position = computeSkinnedPosition(vertex, jointMatrices, accum, scratch);
                min.min(position);
                max.max(position);
            }
        }

        if (!Float.isFinite(min.x)) {
            min.set(-0.5f, -0.5f, -0.5f);
            max.set(0.5f, 0.5f, 0.5f);
        }

        Vector3f center = new Vector3f(min).add(max).mul(0.5f);
        float radius = new Vector3f(max).sub(min).length() * 0.5f;
        // In FFXI's coordinate system, Y increases downward, so max.y corresponds to the feet.
        float feetOffsetY = max.y - center.y;
        return new Bounds(center, Math.max(radius, 0.5f), Math.max(feetOffsetY, 0.0f));
    }

    private static Vector3f computeSkinnedPosition(
            SkeletonMeshVertex vertex,
            Matrix4f[] jointMatrices,
            Vector4f accum,
            Vector4f scratch
    ) {
        float joint0Weight = vertex.joint0Weight();
        float joint1Weight = vertex.joint1Weight();
        if (joint1Weight <= 0.0f) {
            joint0Weight = 1.0f;
            joint1Weight = 0.0f;
        } else {
            float total = joint0Weight + joint1Weight;
            if (total > 0.0f && Math.abs(total - 1.0f) > 1.0e-6f) {
                joint0Weight /= total;
                joint1Weight /= total;
            }
        }

        accum.set(0.0f, 0.0f, 0.0f, 0.0f);
        transform(jointMatrices, vertex.jointIndex0(), vertex.p0(), joint0Weight, scratch);
        accum.add(scratch);
        transform(jointMatrices, vertex.jointIndex1(), vertex.p1(), joint1Weight, scratch);
        accum.add(scratch);
        return new Vector3f(accum.x, accum.y, accum.z);
    }

    private static void transform(
            Matrix4f[] jointMatrices,
            Integer jointIndex,
            Vec3f position,
            float weight,
            Vector4f dest
    ) {
        if (position == null || weight == 0.0f) {
            dest.set(0.0f, 0.0f, 0.0f, 0.0f);
            return;
        }

        int index = jointIndex == null ? 0 : Math.max(0, Math.min(jointMatrices.length - 1, jointIndex));
        jointMatrices[index].transform(position.x(), position.y(), position.z(), weight, dest);
    }
}

package com.example.asset.collision;

import com.example.asset.geometry.BoundingBox;
import com.example.asset.geometry.CollisionTriangle;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.RayTriangleCollider;
import com.example.asset.geometry.TerrainType;
import com.example.asset.geometry.TriFlags;
import com.example.asset.geometry.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Door OBB triangle builder and segment raycaster for {@link DynamicCollisionRegistry}.
 */
final class DoorObbHelper {

    private static final float[][] BOX_CORNERS = {
            {-0.5f, -0.5f, 0.5f},
            {0.5f, -0.5f, 0.5f},
            {-0.5f, -0.5f, -0.5f},
            {0.5f, -0.5f, -0.5f},
            {-0.5f, 0.5f, 0.5f},
            {0.5f, 0.5f, 0.5f},
            {-0.5f, 0.5f, -0.5f},
            {0.5f, 0.5f, -0.5f}
    };

    private static final float[][] BOX_NORMALS = {
            {0.0f, -1.0f, 0.0f},
            {0.0f, 0.0f, -1.0f},
            {-1.0f, 0.0f, 0.0f},
            {0.0f, 0.0f, 1.0f},
            {1.0f, 0.0f, 0.0f},
            {0.0f, 1.0f, 0.0f}
    };

    private static final int[][] BOX_TRIS = {
            {2, 3, 6, 1}, {3, 7, 6, 1},
            {0, 2, 4, 2}, {2, 6, 4, 2},
            {1, 0, 5, 3}, {0, 4, 5, 3},
            {3, 1, 7, 4}, {1, 5, 7, 4},
            {6, 7, 4, 5}, {7, 5, 4, 5},
            {0, 1, 2, 0}, {1, 3, 2, 0}
    };

    private DoorObbHelper() {
    }

    static List<CollisionTriangle> buildObbTriangles(Vector3f center, Vector3f size, float yawRadians) {
        float sx = Math.abs(size.x());
        float sy = Math.abs(size.y());
        float sz = Math.abs(size.z());
        float sin = (float) Math.sin(yawRadians);
        float cos = (float) Math.cos(yawRadians);

        Vector3f[] verts = new Vector3f[8];
        for (int i = 0; i < 8; i++) {
            float lx = BOX_CORNERS[i][0] * sx;
            float ly = BOX_CORNERS[i][1] * sy;
            float lz = BOX_CORNERS[i][2] * sz;
            verts[i] = new Vector3f(
                    center.x() + lx * cos + lz * sin,
                    center.y() + ly,
                    center.z() - lx * sin + lz * cos
            );
        }

        List<CollisionTriangle> tris = new ArrayList<>(12);
        TriFlags flags = new TriFlags(0);
        for (int[] t : BOX_TRIS) {
            float[] n = BOX_NORMALS[t[3]];
            Vector3f normal = new Vector3f(
                    n[0] * cos + n[2] * sin,
                    n[1],
                    -n[0] * sin + n[2] * cos
            ).normalize();
            tris.add(new CollisionTriangle(verts[t[0]], verts[t[1]], verts[t[2]], normal, flags, TerrainType.STONE));
        }
        return List.copyOf(tris);
    }

    static RayHit raycastTriangles(
            List<CollisionTriangle> triangles,
            Vector3f start,
            Vector3f dir,
            float len,
            float minDistance,
            RayHit currentBest
    ) {
        RayHit best = currentBest;
        for (CollisionTriangle tri : triangles) {
            Optional<RayHit> hit = RayTriangleCollider.intersect(tri, start, dir, false, len);
            if (hit.isPresent() && hit.get().distance() >= minDistance) {
                if (best == null || hit.get().distance() < best.distance()) {
                    best = hit.get();
                }
            }
        }
        return best;
    }

    static BoundingBox boundsOf(List<CollisionTriangle> triangles) {
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : triangles) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        return bbox.build();
    }
}

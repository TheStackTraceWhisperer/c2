package catalyst.sim.collision;

import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.CollisionTriangle;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * An uninstanced collision mesh in local model space.
 */
public record CollisionMesh(
        int fileOffset,
        List<CollisionTriangle> triangles,
        BoundingBox boundingBox
) {

    public CollisionMesh {
        Objects.requireNonNull(triangles, "triangles must not be null");
        Objects.requireNonNull(boundingBox, "boundingBox must not be null");
        triangles = Collections.unmodifiableList(triangles);
    }

    public static CollisionMesh ofTriangles(int fileOffset, List<CollisionTriangle> triangles) {
        Objects.requireNonNull(triangles, "triangles must not be null");
        BoundingBox.Builder bbox = BoundingBox.builder();
        for (CollisionTriangle tri : triangles) {
            bbox.include(tri.v0()).include(tri.v1()).include(tri.v2());
        }
        return new CollisionMesh(fileOffset, triangles, bbox.build());
    }
}

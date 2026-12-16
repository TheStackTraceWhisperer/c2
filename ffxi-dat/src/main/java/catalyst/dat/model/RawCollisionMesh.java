package catalyst.dat.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Raw uninstanced collision mesh triangles in local model space.
 */
public record RawCollisionMesh(
        int fileOffset,
        List<RawCollisionTriangle> triangles
) {

    public RawCollisionMesh {
        Objects.requireNonNull(triangles, "triangles must not be null");
        triangles = Collections.unmodifiableList(triangles);
    }
}

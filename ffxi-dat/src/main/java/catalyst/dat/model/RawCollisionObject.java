package catalyst.dat.model;

import java.util.Objects;

/**
 * Raw collision object pairing a mesh and placement transform in a zone DAT.
 */
public record RawCollisionObject(
        int fileOffset,
        RawCollisionMesh mesh,
        RawCollisionTransform transform
) {

    public RawCollisionObject {
        Objects.requireNonNull(mesh, "mesh must not be null");
        Objects.requireNonNull(transform, "transform must not be null");
    }
}

package catalyst.dat.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Group of raw collision objects referenced by a cell in the 2D collision spatial grid.
 */
public record RawCollisionObjectGroup(
        int fileOffset,
        List<RawCollisionObject> collisionObjects
) {

    public RawCollisionObjectGroup {
        Objects.requireNonNull(collisionObjects, "collisionObjects must not be null");
        collisionObjects = Collections.unmodifiableList(collisionObjects);
    }
}

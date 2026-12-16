package catalyst.dat.model;

import java.util.Objects;

/**
 * Raw 4x4 instance transforms and metadata parsed for an FFXI collision mesh placement.
 */
public record RawCollisionTransform(
        int fileOffset,
        float[] toWorldSpace16,
        float[] toCollisionSpace16,
        int mapId,
        int miscFlags,
        Integer subAreaLinkId,
        int lightIndicesPacked,
        String environmentId,
        float yMin,
        float yMax
) {

    public RawCollisionTransform {
        Objects.requireNonNull(toWorldSpace16, "toWorldSpace16 must not be null");
        Objects.requireNonNull(toCollisionSpace16, "toCollisionSpace16 must not be null");
        if (toWorldSpace16.length != 16 || toCollisionSpace16.length != 16) {
            throw new IllegalArgumentException("Collision transform matrices must contain 16 floats");
        }
        toWorldSpace16 = toWorldSpace16.clone();
        toCollisionSpace16 = toCollisionSpace16.clone();
        environmentId = environmentId != null ? environmentId : "";
        yMin = Float.isNaN(yMin) ? Float.NEGATIVE_INFINITY : yMin;
        yMax = Float.isNaN(yMax) ? Float.POSITIVE_INFINITY : yMax;
    }

    @Override
    public float[] toWorldSpace16() {
        return toWorldSpace16.clone();
    }

    @Override
    public float[] toCollisionSpace16() {
        return toCollisionSpace16.clone();
    }
}

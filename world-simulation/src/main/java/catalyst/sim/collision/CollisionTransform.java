package catalyst.sim.collision;

import catalyst.sim.geometry.Matrix4f;

import java.util.Objects;

/**
 * Coordinate space transforms and metadata for instancing a collision mesh.
 */
public record CollisionTransform(
        int fileOffset,
        Matrix4f toWorldSpace,
        Matrix4f toCollisionSpace,
        int mapId,
        int miscFlags,
        Integer subAreaLinkId,
        int lightIndicesPacked,
        String environmentId,
        float yMin,
        float yMax
) {

    public CollisionTransform {
        Objects.requireNonNull(toWorldSpace, "toWorldSpace must not be null");
        Objects.requireNonNull(toCollisionSpace, "toCollisionSpace must not be null");
        environmentId = environmentId != null ? environmentId : "";
        yMin = Float.isNaN(yMin) ? Float.NEGATIVE_INFINITY : yMin;
        yMax = Float.isNaN(yMax) ? Float.POSITIVE_INFINITY : yMax;
    }

    public CollisionTransform(
            int fileOffset,
            Matrix4f toWorldSpace,
            Matrix4f toCollisionSpace,
            int mapId,
            int miscFlags,
            Integer subAreaLinkId,
            int lightIndicesPacked,
            String environmentId
    ) {
        this(
                fileOffset,
                toWorldSpace,
                toCollisionSpace,
                mapId,
                miscFlags,
                subAreaLinkId,
                lightIndicesPacked,
                environmentId,
                Float.NEGATIVE_INFINITY,
                Float.POSITIVE_INFINITY
        );
    }

    public boolean isMirrored() {
        return (miscFlags & 0x1) != 0;
    }

    public boolean isLateResolved() {
        return (miscFlags & 0x2) != 0;
    }

    public boolean isCovered() {
        return (miscFlags & 0x4) != 0;
    }

    /**
     * Decodes the object's type-9 water surface height from {@code miscFlags} bits 6..25
     * (signed, in 1/256 world units).
     */
    public float waterHeight() {
        return ((miscFlags << 6) >> 12) / 256.0f;
    }

    /** Returns the 0-based zone point-light index for slot {@code 0..3}, or {@code -1} if unset. */
    public int pointLightIndex(int slot) {
        if (slot < 0 || slot > 3) {
            return -1;
        }
        int raw = (lightIndicesPacked >>> (8 * slot)) & 0xFF;
        return raw > 0 ? raw - 1 : -1;
    }

    public static CollisionTransform ofRaw(
            int fileOffset,
            float[] toWorld16,
            float[] toColl16,
            int mapId,
            int miscFlags,
            Integer subAreaLinkId,
            int lightIndicesPacked,
            String environmentId,
            float yMin,
            float yMax
    ) {
        return new CollisionTransform(
                fileOffset,
                Matrix4f.fromArray(toWorld16),
                Matrix4f.fromArray(toColl16),
                mapId,
                miscFlags,
                subAreaLinkId,
                lightIndicesPacked,
                environmentId,
                yMin,
                yMax
        );
    }
}

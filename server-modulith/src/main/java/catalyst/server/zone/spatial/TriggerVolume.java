package catalyst.server.zone.spatial;

import java.util.Objects;

/**
 * Spatial trigger region supporting Y-rotated cuboids (via {@link FastMath3D}),
 * infinite-height cylinders, and 3D spheres matching Landsandboat's trigger areas.
 */
public final class TriggerVolume {

    public enum Shape {
        CUBOID,
        CYLINDER,
        SPHERE
    }

    private final String id;
    private final int param;
    private final Shape shape;
    private final float centerX;
    private final float centerY;
    private final float centerZ;
    private final float extentX;
    private final float extentY;
    private final float extentZ;
    private final float yawDegrees;
    private final float radiusSq;

    private TriggerVolume(
            String id,
            int param,
            Shape shape,
            float centerX,
            float centerY,
            float centerZ,
            float extentX,
            float extentY,
            float extentZ,
            float yawDegrees,
            float radius
    ) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.param = param;
        this.shape = shape;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.extentX = Math.abs(extentX);
        this.extentY = Math.abs(extentY);
        this.extentZ = Math.abs(extentZ);
        this.yawDegrees = yawDegrees;
        this.radiusSq = radius * radius;
    }

    public static TriggerVolume cuboid(
            String id,
            int param,
            float centerX,
            float centerY,
            float centerZ,
            float extentX,
            float extentY,
            float extentZ,
            float yawDegrees
    ) {
        return new TriggerVolume(
                id, param, Shape.CUBOID, centerX, centerY, centerZ, extentX, extentY, extentZ, yawDegrees, 0.0f);
    }

    public static TriggerVolume cylinder(String id, int param, float centerX, float centerZ, float radius) {
        return new TriggerVolume(
                id, param, Shape.CYLINDER, centerX, 0.0f, centerZ, 0.0f, 0.0f, 0.0f, 0.0f, Math.max(0.0f, radius));
    }

    public static TriggerVolume sphere(
            String id, int param, float centerX, float centerY, float centerZ, float radius) {
        return new TriggerVolume(
                id, param, Shape.SPHERE, centerX, centerY, centerZ, 0.0f, 0.0f, 0.0f, 0.0f, Math.max(0.0f, radius));
    }

    public String id() {
        return id;
    }

    public int param() {
        return param;
    }

    public Shape shape() {
        return shape;
    }

    public boolean contains(float x, float y, float z) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            return false;
        }
        return switch (shape) {
            case CUBOID -> FastMath3D.lineSegmentIntersectsObb(
                    x, y, z, x, y, z, centerX, centerY, centerZ, extentX, extentY, extentZ, yawDegrees);
            case CYLINDER -> {
                float dx = x - centerX;
                float dz = z - centerZ;
                yield dx * dx + dz * dz <= radiusSq;
            }
            case SPHERE -> {
                float dx = x - centerX;
                float dy = y - centerY;
                float dz = z - centerZ;
                yield dx * dx + dy * dy + dz * dz <= radiusSq;
            }
        };
    }

    public boolean intersectsSegment(float sx, float sy, float sz, float ex, float ey, float ez) {
        if (shape == Shape.CUBOID) {
            return FastMath3D.lineSegmentIntersectsObb(
                    sx, sy, sz, ex, ey, ez, centerX, centerY, centerZ, extentX, extentY, extentZ, yawDegrees);
        }
        return contains(sx, sy, sz) || contains(ex, ey, ez);
    }
}

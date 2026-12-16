package catalyst.sim.volume;

import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.Vector3f;
import lombok.Getter;
import lombok.ToString;

/**
 * Authentic FFXI zone interaction volume (Zonelines, Zone Entrances, Doors, Fishing areas).
 * Extracted from section 0x36 ("RID") of zone DAT files.
 */
@Getter
@ToString
public final class ZoneInteraction {

    private final Vector3f position;
    private final Vector3f orientation;
    private final Vector3f size;
    private final String sourceId;
    private final String destId;
    private final int param;
    private final int mapId;
    private final int flags;
    private final short floor0;
    private final short floor1;
    private final BoundingBox boundingBox;

    public ZoneInteraction(Vector3f position, Vector3f orientation, Vector3f size,
                           String sourceId, String destId, int param, int mapId) {
        this(position, orientation, size, sourceId, destId, param, mapId, 0, (short) 0, (short) 0);
    }

    public ZoneInteraction(Vector3f position, Vector3f orientation, Vector3f size,
                           String sourceId, String destId, int param, int mapId,
                           int flags, short floor0, short floor1) {
        this.position = position;
        this.orientation = orientation;
        this.size = size;
        this.sourceId = sourceId;
        this.destId = destId;
        this.param = param;
        this.mapId = mapId;
        this.flags = flags;
        this.floor0 = floor0;
        this.floor1 = floor1;

        // Compute axis-aligned bounding box around center position
        float halfX = Math.max(0.5f, Math.abs(size.x()) / 2.0f);
        float halfY = Math.max(1.0f, Math.abs(size.y()) / 2.0f);
        float halfZ = Math.max(0.5f, Math.abs(size.z()) / 2.0f);

        Vector3f min = new Vector3f(position.x() - halfX, position.y() - halfY, position.z() - halfZ);
        Vector3f max = new Vector3f(position.x() + halfX, position.y() + halfY, position.z() + halfZ);
        this.boundingBox = new BoundingBox(min, max);
    }

    public boolean isZoneLine() {
        return sourceId != null && sourceId.startsWith("z") && destId != null && !destId.isEmpty();
    }

    public boolean isZoneEntrance() {
        return sourceId != null && sourceId.startsWith("z") && (destId == null || destId.isEmpty());
    }

    public boolean isDoor() {
        return sourceId != null && sourceId.startsWith("_");
    }

    public boolean isLift() {
        return sourceId != null && sourceId.startsWith("@");
    }

    public boolean isSubAreaTrigger() {
        return sourceId != null && (sourceId.startsWith("m") || sourceId.startsWith("M"));
    }

    public boolean isFishingArea() {
        return sourceId != null && sourceId.startsWith("f");
    }

    public boolean isMogHouse() {
        return destId != null && (destId.startsWith("zmr") || destId.startsWith("zms"));
    }

    /** Returns the raw RID class word stored in {@code orientation.x()} (0 for primary sub-area triggers). */
    public int ridClass() {
        return orientation != null ? Float.floatToRawIntBits(orientation.x()) : 0;
    }

    /** Returns the lift floor height in world Y for floor {@code 0} or {@code 1}. */
    public float liftFloorY(int floorIndex) {
        short raw = floorIndex <= 0 ? floor0 : floor1;
        return position.y() + raw / 256.0f;
    }

    /** Returns the lift surface type from {@code flags} bits 4..7 (sign-extended). */
    public byte liftSurfaceType() {
        return (byte) ((flags << 24) >> 28);
    }

    /**
     * Tests whether {@code (x, y, z)} lies inside the Y-rotated oriented bounding box of this RID region.
     */
    public boolean containsOriented(float x, float y, float z) {
        if (position == null || size == null || orientation == null) {
            return false;
        }
        float dx = x - position.x();
        float dy = y - position.y();
        float dz = z - position.z();
        float sin = (float) Math.sin(-orientation.y());
        float cos = (float) Math.cos(-orientation.y());
        float lx = dx * cos + dz * sin;
        float lz = -dx * sin + dz * cos;
        return Math.abs(lx) <= Math.abs(size.x()) * 0.5f
                && Math.abs(dy) <= Math.abs(size.y()) * 0.5f
                && Math.abs(lz) <= Math.abs(size.z()) * 0.5f;
    }

    /**
     * Decodes the destination zone ID from the base-36 retail FFXI zoneline identifier.
     * Matches the authentic engine logic in XIM and retail DATs:
     * Characters 1 and 2 encode the zoneId in base-36, with overflow handling for special zones.
     */
    public Integer getTargetZoneId() {
        if (!isZoneLine() || destId == null || destId.length() < 3 || isMogHouse()) {
            return null;
        }
        int v1 = decodeBase36Char(destId.charAt(1));
        int v2 = decodeBase36Char(destId.charAt(2));
        if (v1 < 0 || v2 < 0) {
            return null;
        }
        int rawZoneId = v1 * 36 + v2;
        int entranceOverflowOffset = 18 * 36; // 648
        if (rawZoneId < entranceOverflowOffset || rawZoneId == 0x333 || rawZoneId == 0x334) {
            return rawZoneId;
        }
        return rawZoneId - entranceOverflowOffset;
    }

    private static int decodeBase36Char(char ch) {
        char c = Character.toLowerCase(ch);
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 10;
        }
        return -1;
    }

    /**
     * Checks if a 3D coordinate falls inside this interaction volume.
     */
    public boolean contains(float x, float y, float z) {
        return x >= boundingBox.min().x() && x <= boundingBox.max().x() &&
               y >= boundingBox.min().y() && y <= boundingBox.max().y() &&
               z >= boundingBox.min().z() && z <= boundingBox.max().z();
    }

    /**
     * Checks if a 2D horizontal coordinate (ignoring small height variances) intersects the zoneline.
     */
    public boolean containsHorizontal(float x, float z, float tolerance) {
        return x >= (boundingBox.min().x() - tolerance) && x <= (boundingBox.max().x() + tolerance) &&
               z >= (boundingBox.min().z() - tolerance) && z <= (boundingBox.max().z() + tolerance);
    }

    public static ZoneInteraction ofRaw(
            float posX, float posY, float posZ,
            float rotX, float rotY, float rotZ,
            float sizeX, float sizeY, float sizeZ,
            String sourceId, String destId, int param, int mapId,
            int flags, short floor0, short floor1
    ) {
        return new ZoneInteraction(
                new Vector3f(posX, posY, posZ),
                new Vector3f(rotX, rotY, rotZ),
                new Vector3f(sizeX, sizeY, sizeZ),
                sourceId, destId, param, mapId, flags, floor0, floor1
        );
    }
}

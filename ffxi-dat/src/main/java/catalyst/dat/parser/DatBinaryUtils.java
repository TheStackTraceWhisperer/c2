package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.BgraColor;
import catalyst.dat.model.Quat4f;
import catalyst.dat.model.Vec2f;
import catalyst.dat.model.Vec3f;

/**
 * Package-private binary reading, bounds-checking, and slicing helpers shared across DAT section parsers.
 */
final class DatBinaryUtils {

    private DatBinaryUtils() {
    }

    static ByteReader copyReader(ByteReader byteReader) {
        ByteReader copy = new ByteReader(byteReader.getBytes().clone(), byteReader.getResourceName());
        copy.setPosition(byteReader.getPosition());
        return copy;
    }

    static int getSectionEnd(SectionHeader header, ByteReader byteReader) {
        return Math.min(header.getNextSectionOffset(), byteReader.getBytes().length);
    }

    static String sectionTypeName(SectionHeader header) {
        return header.getSectionType() == null ? null : header.getSectionType().name();
    }

    static boolean canRead(ByteReader byteReader, int sectionEnd, int size) {
        return size >= 0 && byteReader.getPosition() >= 0 && (long) byteReader.getPosition() + size <= sectionEnd;
    }

    static void requireCanRead(ByteReader byteReader, int sectionEnd, int size, String label, String sectionId) {
        if (!canRead(byteReader, sectionEnd, size)) {
            throw new IllegalStateException("[" + sectionId + "] Cannot read " + label + " at 0x"
                    + Integer.toHexString(byteReader.getPosition()));
        }
    }

    static void requireCanReadAt(long position, long sectionEnd, long size, String label, String sectionId) {
        if (position < 0 || size < 0 || position + size > sectionEnd) {
            throw new IllegalStateException("[" + sectionId + "] Cannot read " + label + " at 0x"
                    + Long.toHexString(position));
        }
    }

    /**
     * Verifies that {@code count} elements of {@code elementSize} bytes fit between the reader position and the
     * section end. Must be called BEFORE allocating collections sized from untrusted counts.
     */
    static void requireCountFits(ByteReader byteReader, int sectionEnd, long count, long elementSize,
            String label, String sectionId) {
        long available = Math.min((long) sectionEnd, (long) byteReader.getBytes().length) - byteReader.getPosition();
        if (count < 0 || byteReader.getPosition() < 0 || elementSize < 0
                || (elementSize > 0 && count > available / elementSize)) {
            throw new IllegalStateException("[" + sectionId + "] Implausible count " + count + " for " + label + " at 0x"
                    + Integer.toHexString(byteReader.getPosition()));
        }
    }

    static String readFixedString(ByteReader byteReader, int sectionEnd, int length) {
        if (length <= 0 || !canRead(byteReader, sectionEnd, 1)) {
            return "";
        }
        int readable = Math.min(length, sectionEnd - byteReader.getPosition());
        if (readable <= 0) {
            return "";
        }
        String raw = byteReader.nextString(readable);
        return sanitizeZeroTerminatedPrefix(raw);
    }

    static String readTrimmedFixedString(ByteReader byteReader, int sectionEnd, int length) {
        return readFixedString(byteReader, sectionEnd, length).trim();
    }

    static String sanitizeZeroTerminatedPrefix(String value) {
        if (value == null) {
            return "";
        }
        int end = value.indexOf('\0');
        return end >= 0 ? value.substring(0, end) : value;
    }

    static Vec2f readVec2f(ByteReader byteReader) {
        return new Vec2f(byteReader.nextFloat(), byteReader.nextFloat());
    }

    static Vec3f readVec3f(ByteReader byteReader) {
        return new Vec3f(byteReader.nextFloat(), byteReader.nextFloat(), byteReader.nextFloat());
    }

    static Quat4f readQuat4f(ByteReader byteReader) {
        return new Quat4f(byteReader.nextFloat(), byteReader.nextFloat(), byteReader.nextFloat(), byteReader.nextFloat());
    }

    static BgraColor readBgraColor(ByteReader byteReader) {
        return new BgraColor(byteReader.next8(), byteReader.next8(), byteReader.next8(), byteReader.next8());
    }

    static void expectZero(int value, String sectionId, String label) {
        if (value != 0) {
            throw new IllegalStateException("[" + sectionId + "] Expected zero for " + label + ", got 0x"
                    + Integer.toHexString(value));
        }
    }

    static boolean isZeroString(String value) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != 0) {
                return false;
            }
        }
        return true;
    }
}

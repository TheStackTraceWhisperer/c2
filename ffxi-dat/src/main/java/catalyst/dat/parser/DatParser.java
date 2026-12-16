package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import java.util.ArrayList;
import java.util.List;

public class DatParser {

    /** Maximum nesting of zone space-partition nodes accepted from untrusted data. */
    static final int MAX_SPACE_TREE_DEPTH = ZoneSectionParser.MAX_SPACE_TREE_DEPTH;

    /** Size in bytes of a section header as laid out by {@link SectionHeader#read(ByteReader)}. */
    private static final int SECTION_HEADER_SIZE = 0x10;

    /**
     * Lists the section headers of a DAT. This is a read-only scan: section headers are not encrypted, so
     * neither a copy of the data nor any decryption is required. Sections with an unknown type code are
     * not returned (their size is still honoured so the scan can continue past them).
     */
    public static List<SectionHeader> parseSections(ByteReader byteReader) {
        List<SectionHeader> headers = new ArrayList<>();
        if (byteReader == null) {
            return headers;
        }
        ByteReader scanReader = new ByteReader(byteReader.getBytes(), byteReader.getResourceName());
        scanReader.setPosition(byteReader.getPosition());

        while (scanReader.hasMore()) {
            if (scanReader.remaining() < SECTION_HEADER_SIZE) {
                break;
            }
            int start = scanReader.getPosition();
            SectionHeader header = readHeaderOrNull(scanReader);
            int nextOffset;
            if (header != null) {
                headers.add(header);
                nextOffset = header.getNextSectionOffset();
            } else {
                nextOffset = peekNextSectionOffset(scanReader.getBytes(), start);
            }
            if (nextOffset <= start || nextOffset > scanReader.getBytes().length) {
                break;
            }
            scanReader.setPosition(nextOffset);
        }

        return headers;
    }

    /**
     * Reads a section header, returning {@code null} (instead of throwing) when the section type code is
     * unknown. The reader position is unspecified afterwards; callers must reposition it.
     */
    static SectionHeader readHeaderOrNull(ByteReader reader) {
        int start = reader.getPosition();
        if (!knownSectionTypeAt(reader.getBytes(), start)) {
            return null;
        }
        SectionHeader header = new SectionHeader();
        header.read(reader);
        return header;
    }

    private static boolean knownSectionTypeAt(byte[] bytes, int start) {
        if (start < 0 || (long) start + 8 > bytes.length) {
            return false;
        }
        int code = readMeta(bytes, start) & 0x7F;
        for (SectionType type : SectionType.values()) {
            if (type.getCode() >= 0 && type.getCode() == code) {
                return true;
            }
        }
        return false;
    }

    private static int readMeta(byte[] bytes, int start) {
        return (bytes[start + 4] & 0xFF) | ((bytes[start + 5] & 0xFF) << 8)
                | ((bytes[start + 6] & 0xFF) << 16) | ((bytes[start + 7] & 0xFF) << 24);
    }

    /** Computes start + size for a header at {@code start} without needing a known type; -1 if unreadable. */
    static int peekNextSectionOffset(byte[] bytes, int start) {
        if (start < 0 || (long) start + 8 > bytes.length) {
            return -1;
        }
        long size = (((long) readMeta(bytes, start) >>> 7) & 0xFFFFF) * 0x10L;
        long next = start + size;
        return next > Integer.MAX_VALUE ? -1 : (int) next;
    }

    public static DatResourceGraph parseResourceGraph(ByteReader byteReader) {
        return DatResourceGraphBuilder.build(byteReader);
    }
}

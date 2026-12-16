package catalyst.dat.parser;

import catalyst.dat.io.ByteReader;
import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;

import java.util.ArrayList;
import java.util.List;

/**
 * Scans binary DAT byte streams to index all contained section headers.
 */
public final class DatSectionScanner {

    private DatSectionScanner() {
    }

    /**
     * Scans through all sequential sections in a DAT stream until the enclosing root directory
     * closes via {@code S00_End}, the end of the buffer is reached, or an invalid section size
     * is encountered. Nested {@code S01_Directory} blocks increment directory depth so inner
     * {@code S00_End} markers close only their local directory.
     */
    public static List<SectionHeader> scanSections(ByteReader reader) {
        List<SectionHeader> headers = new ArrayList<>();
        int directoryDepth = 0;

        while (reader.remaining() >= 16) {
            SectionHeader header = SectionHeader.readLenient(reader);
            headers.add(header);

            if (header.getSectionType() == SectionType.S01_Directory) {
                directoryDepth++;
            } else if (header.getSectionType() == SectionType.S00_End) {
                directoryDepth--;
                if (directoryDepth <= 0) {
                    break;
                }
            }

            int nextOffset = header.getNextSectionOffset();
            if (nextOffset <= header.getSectionStartPosition() || nextOffset > reader.getBytes().length) {
                break;
            }
            reader.setPosition(nextOffset);
        }

        return headers;
    }

    /**
     * Slices the payload data (excluding the 16-byte header) for a specific section.
     */
    public static ByteReader extractPayload(ByteReader streamReader, SectionHeader header) {
        int payloadSize = Math.max(0, header.getSectionSize() - 16);
        return new ByteReader(streamReader.subBuffer(header.getDataStartPosition(), payloadSize),
                streamReader.getResourceName());
    }
}

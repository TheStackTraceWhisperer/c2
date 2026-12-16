package catalyst.dat.io;

public class SectionHeader {
    private String sectionId;
    private SectionType sectionType;
    private int sectionStartPosition;
    private int dataStartPosition;
    private int sectionSize;

    public static SectionHeader readLenient(ByteReader byteReader) {
        SectionHeader header = new SectionHeader();
        header.readInternal(byteReader, false);
        return header;
    }

    public void read(ByteReader byteReader) {
        readInternal(byteReader, true);
    }

    private void readInternal(ByteReader byteReader, boolean strict) {
        this.sectionStartPosition = byteReader.getPosition();
        this.dataStartPosition = sectionStartPosition + 0x10;
        this.sectionId = byteReader.nextString(4);

        int sectionMeta = byteReader.next32();
        int code = sectionMeta & 0x7F;
        this.sectionType = strict ? SectionType.fromCode(code) : SectionType.fromCodeOrUnhandled(code);
        this.sectionSize = ((sectionMeta >>> 7) & 0xFFFFF) * 0x10;

        byteReader.align0x10();
    }

    public String getSectionId() {
        return sectionId;
    }

    public SectionType getSectionType() {
        return sectionType;
    }

    public int getSectionStartPosition() {
        return sectionStartPosition;
    }

    public int getDataStartPosition() {
        return dataStartPosition;
    }

    public int getSectionSize() {
        return sectionSize;
    }

    public int getNextSectionOffset() {
        return sectionStartPosition + sectionSize;
    }

    @Override
    public String toString() {
        return String.format("[%s] Type: %s | Start: 0x%X | Size: 0x%X",
                sectionId, sectionType, sectionStartPosition, sectionSize);
    }
}

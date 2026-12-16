package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.TextureResource;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private parser for {@link SectionType#S20_Texture} DAT sections.
 */
@Slf4j
final class TextureSectionParser {

    private TextureSectionParser() {
    }

    static TextureResource parse(SectionHeader header, ByteReader byteReader) {
        // XIM: byteReader.offsetFrom(sectionHeader, 0x10) → position to data start
        byteReader.setPosition(header.getDataStartPosition());
        DatBinaryUtils.requireCanRead(byteReader, DatBinaryUtils.getSectionEnd(header, byteReader), 57,
                "texture header", header.getSectionId());

        // XIM: val type = byteReader.next8()
        //      if type != 0x91 && type != 0xA1 && type != 0xB1 → warn, return null
        int type = byteReader.next8();
        if (type != 0x91 && type != 0xA1 && type != 0xB1) {
            log.warn("[{}] Don't know how to handle texture type: 0x{}", header.getSectionId(),
                    String.format("%02X", type));
            return null;
        }

        // XIM: val textureName = byteReader.nextString(0x10)
        String textureName = byteReader.nextString(0x10);

        byteReader.next32(); // 0x28?
        int width = byteReader.next32();
        int height = byteReader.next32();
        byteReader.next16(); // 0x01?
        int bitCount = byteReader.next16();

        // XIM: expectZero × 5
        for (int i = 0; i < 5; i++) {
            int zero = byteReader.next32();
            if (zero != 0) {
                throw new IllegalStateException("[" + header.getSectionId()
                        + "] Expected zero dword at texture header, got 0x" + Integer.toHexString(zero));
            }
        }
        byteReader.next32(); // 0x10 or 0x20?

        // XIM: 0xB1 reads one extra dword before pixel data
        String dxtType = "";
        if (type == 0xB1) {
            byteReader.next32(); // 1?
        } else if (type == 0xA1) {
            dxtType = byteReader.nextString(4);
            byteReader.next32(); // size hint
            byteReader.next32(); // size hint
        }

        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        return new TextureResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                type,
                textureName,
                -1,
                width,
                height,
                bitCount,
                dxtType
        );
    }
}

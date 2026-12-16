package catalyst.dat.crypto;

import catalyst.dat.io.ByteReader;
import catalyst.dat.io.ByteReaderMutator;
import catalyst.dat.io.SectionHeader;

public class ZoneDecryptor {

    private static void offsetFrom(ByteReader byteReader, SectionHeader sectionHeader, int offset) {
        if (sectionHeader != null) {
            byteReader.setPosition(sectionHeader.getSectionStartPosition() + offset);
        }
    }

    public static void decryptZoneObjects(SectionHeader sectionHeader, ByteReader byteReader) {
        byte[] keyTable1 = KeyTables.getKeyTable1();

        offsetFrom(byteReader, sectionHeader, 0x10);

        int metadata = byteReader.next32();
        int decodeLength = metadata & 0x00FFFFFF;
        int mode = (metadata >>> 24) & 0xFF;

        if (mode <= 0x1A) {
            return;
        }

        int keyNodeData = byteReader.next32();
        int nodeCount = keyNodeData & 0x00FFFFFF;
        int keyIndex = (keyNodeData >>> 24) & 0xFF;

        int key = keyTable1[(keyIndex ^ 0xFF) & 0xFF] & 0xFF;
        int keyCounter = 0;
        int consumed = 0;

        if (byteReader.getPosition() + decodeLength > sectionHeader.getNextSectionOffset()) {
            int extra = (byteReader.getPosition() + decodeLength) - sectionHeader.getNextSectionOffset();
            decodeLength -= Math.max(0, extra);
        }

        while (consumed < decodeLength) {
            int xorLength = ((key >>> 4) & 7) + 16;
            boolean shouldApplyMask = (key & 1) != 0;
            boolean hasRemainingLength = consumed + xorLength < decodeLength;

            if (shouldApplyMask && hasRemainingLength) {
                for (int i = 0; i < xorLength; i++) {
                    ByteReaderMutator.xorNext(byteReader, (byte) 0xFF);
                }
            } else {
                byteReader.setPosition(byteReader.getPosition() + xorLength);
            }

            keyCounter++;
            key += keyCounter;
            consumed += xorLength;
        }

        // Deobfuscate object names
        offsetFrom(byteReader, sectionHeader, 0x30);
        int pos = byteReader.getPosition();
        for (int i = 0; i < nodeCount; i++) {
            byteReader.setPosition(pos + i * 0x64);
            for (int j = 0; j < 0x10; j++) {
                ByteReaderMutator.xorNext(byteReader, (byte) 0x55);
            }
        }
    }

    public static void decryptZoneMesh(SectionHeader sectionHeader, ByteReader byteReader, boolean reencrypt) {
        if (reencrypt) {
            decryptZoneMeshSecondPass(sectionHeader, byteReader);
            decryptZoneMeshFirstPass(sectionHeader, byteReader);
        } else {
            decryptZoneMeshFirstPass(sectionHeader, byteReader);
            decryptZoneMeshSecondPass(sectionHeader, byteReader);
        }
        offsetFrom(byteReader, sectionHeader, 0x10);
    }

    public static void decryptZoneMesh(SectionHeader sectionHeader, ByteReader byteReader) {
        decryptZoneMesh(sectionHeader, byteReader, false);
    }

    private static void decryptZoneMeshFirstPass(SectionHeader sectionHeader, ByteReader byteReader) {
        byte[] keyTable1 = KeyTables.getKeyTable1();

        offsetFrom(byteReader, sectionHeader, 0x10);

        int metadata = byteReader.next32();
        int totalSize = metadata & 0x00FFFFFF;
        int decodeLength = totalSize - 0x8;

        int mode = (metadata >>> 24) & 0xFF;
        if (mode < 0x5) {
            return;
        }

        byteReader.next8(); // skip metadata byte
        int keyIndex = byteReader.next8();
        byteReader.next16(); // skip unused bytes

        int key = keyTable1[(keyIndex ^ 0xF0) & 0xFF] & 0xFF;
        int keyCounter = 0;

        for (int i = 0; i < decodeLength; i++) {
            int keyMod = ((key & 0xFF) << 8) | (key & 0xFF);
            keyCounter++;
            key += keyCounter;

            byte mask = (byte) (keyMod >>> (key & 0x7));
            ByteReaderMutator.xorNext(byteReader, mask);
            keyCounter++;
            key += keyCounter;
        }
    }

    private static void decryptZoneMeshSecondPass(SectionHeader sectionHeader, ByteReader byteReader) {
        byte[] keyTable2 = KeyTables.getKeyTable2();

        offsetFrom(byteReader, sectionHeader, 0x10);

        int metadata = byteReader.next32();
        int totalSize = metadata & 0x00FFFFFF;
        int decodeLength = totalSize - 0x8;

        byteReader.next8();

        int key1 = byteReader.next8() ^ 0xF0;
        int key2 = keyTable2[key1 & 0xFF] & 0xFF;

        int decodeCount = (decodeLength & (~0xF)) / 2;

        boolean needsSecondPass = byteReader.next16() == 0xFFFF;
        if (!needsSecondPass) {
            return;
        }

        for (int i = 0; i < decodeCount; i += 8) {
            if ((key2 & 1) == 1) {
                ByteReaderMutator.swapNext8(byteReader, decodeCount, 8);
            } else {
                byteReader.setPosition(byteReader.getPosition() + 8);
            }

            key1 += 9;
            key2 += key1;
        }
    }
}

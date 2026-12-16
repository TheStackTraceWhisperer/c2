package catalyst.dat.parser;

import catalyst.dat.io.ByteReader;
import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.model.RawZoneInteraction;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Parses zone interaction volumes (Zonelines, Entrances, Doors, Fishing boundaries)
 * from section 0x36 ("RID") within FFXI zone DAT files.
 */
@Slf4j
public final class ZoneInteractionParser {

    private ZoneInteractionParser() {
    }

    public static List<RawZoneInteraction> parseInteractions(byte[] datBytes) {
        if (datBytes == null || datBytes.length == 0) {
            return Collections.emptyList();
        }
        ByteReader reader = new ByteReader(datBytes);
        List<SectionHeader> sections = DatSectionScanner.scanSections(reader);

        List<RawZoneInteraction> interactions = new ArrayList<>();
        for (SectionHeader header : sections) {
            if (header.getSectionType() == SectionType.S36_ZoneInteractions) {
                try {
                    ByteReader payload = DatSectionScanner.extractPayload(reader, header);
                    interactions.addAll(parseSection(payload));
                } catch (Exception e) {
                    log.warn("Failed to parse zone interactions in section at offset {}: {}",
                            header.getSectionStartPosition(), e.getMessage());
                }
            }
        }
        return Collections.unmodifiableList(interactions);
    }

    private static List<RawZoneInteraction> parseSection(ByteReader reader) {
        if (reader.remaining() < 24) {
            return Collections.emptyList();
        }
        String magic = DatBinaryUtils.sanitizeZeroTerminatedPrefix(reader.nextString(4));
        if (!magic.startsWith("RID")) {
            log.debug("Zone interaction section magic mismatch: expected 'RID', got '{}'", magic);
            return Collections.emptyList();
        }

        reader.setPosition(reader.getPosition() + 12);
        int dataOffset = reader.next32();
        if (dataOffset > 0 && dataOffset < reader.getBytes().length) {
            reader.setPosition(dataOffset);
        }
        if (reader.remaining() < 16) {
            return Collections.emptyList();
        }

        int numEntries = reader.next32();
        reader.setPosition(reader.getPosition() + 12);

        List<RawZoneInteraction> list = new ArrayList<>(Math.max(0, numEntries));
        for (int i = 0; i < numEntries && reader.remaining() >= 64; i++) {
            list.add(readEntry(reader));
        }
        return list;
    }

    private static RawZoneInteraction readEntry(ByteReader reader) {
        float posX = reader.nextFloat(), posY = reader.nextFloat(), posZ = reader.nextFloat();
        float rotX = reader.nextFloat(), rotY = reader.nextFloat(), rotZ = reader.nextFloat();
        float sizeX = reader.nextFloat(), sizeY = reader.nextFloat(), sizeZ = reader.nextFloat();

        String sourceId = cleanString(reader.nextString(4));
        String destIdRaw = cleanString(reader.nextString(4));
        String destId = (destIdRaw.isEmpty() || isAllNullChars(destIdRaw)) ? null : destIdRaw;

        int param = reader.next32();
        int flagsPos = reader.getPosition();
        int flags = reader.next32();
        reader.setPosition(flagsPos + 2);
        int mapId = reader.next16();

        short floor0 = (short) reader.next16();
        short floor1 = (short) reader.next16();
        reader.setPosition(reader.getPosition() + 8);

        return new RawZoneInteraction(
                posX, posY, posZ, rotX, rotY, rotZ, sizeX, sizeY, sizeZ,
                sourceId, destId, param, mapId, flags, floor0, floor1);
    }

    private static String cleanString(String s) {
        return DatBinaryUtils.sanitizeZeroTerminatedPrefix(s).trim();
    }

    private static boolean isAllNullChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) != 0 && s.charAt(i) != ' ') {
                return false;
            }
        }
        return true;
    }
}

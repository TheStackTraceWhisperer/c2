package com.ffxi.parser;

import com.ffxi.crypto.KeyTables;
import com.ffxi.crypto.ZoneDecryptor;
import com.ffxi.io.ByteReader;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.EndSectionResource;
import com.ffxi.model.ResourceNode;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Slf4j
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
    private static SectionHeader readHeaderOrNull(ByteReader reader) {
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
            if (type.getCode() == code) {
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
    private static int peekNextSectionOffset(byte[] bytes, int start) {
        if (start < 0 || (long) start + 8 > bytes.length) {
            return -1;
        }
        long size = (((long) readMeta(bytes, start) >>> 7) & 0xFFFFF) * 0x10L;
        long next = start + size;
        return next > Integer.MAX_VALUE ? -1 : (int) next;
    }

    public static DatResourceGraph parseResourceGraph(ByteReader byteReader) {
        DirectoryResource root = new DirectoryResource("__root__", null, 0, 0, null);
        if (byteReader == null) {
            return new DatResourceGraph(root);
        }
        // Header scan is read-only (no copy, no decryption); the only copy + decryption happens below.
        boolean zoneResourceDat = parseSections(byteReader).stream()
                .anyMatch(header -> header.getSectionType() == SectionType.S1C_ZoneDef
                        || header.getSectionType() == SectionType.S2E_ZoneMesh);
        ByteReader workingReader = DatBinaryUtils.copyReader(byteReader);

        DirectoryResource currentDirectory = root;
        while (workingReader.hasMore()) {
            if (workingReader.remaining() < SECTION_HEADER_SIZE) {
                break;
            }

            int sectionStart = workingReader.getPosition();
            SectionHeader header = readHeaderOrNull(workingReader);
            if (header == null) {
                int unknownNext = peekNextSectionOffset(workingReader.getBytes(), sectionStart);
                log.debug("Skipping section with unknown type at 0x{}", Integer.toHexString(sectionStart));
                if (unknownNext <= sectionStart || unknownNext > workingReader.getBytes().length) {
                    break;
                }
                workingReader.setPosition(unknownNext);
                continue;
            }

            try {
                currentDirectory = parseGraphSection(header, workingReader, zoneResourceDat, currentDirectory);
            } catch (RuntimeException e) {
                log.warn("[{}] Skipping malformed section at 0x{}: {}", header.getSectionId(),
                        Integer.toHexString(header.getSectionStartPosition()), e.toString());
            }

            int nextOffset = header.getNextSectionOffset();
            if (nextOffset <= header.getSectionStartPosition() || nextOffset > workingReader.getBytes().length) {
                break;
            }
            workingReader.setPosition(nextOffset);
        }

        return new DatResourceGraph(root, byteReader.getResourceName());
    }

    private static void decryptZoneSection(SectionHeader header, ByteReader reader) {
        // Fail fast (and loudly) if the key tables were never loaded; this is a caller error, not bad data.
        KeyTables.keyTable1At(0);
        int currentPos = reader.getPosition();
        if (header.getSectionType() == SectionType.S1C_ZoneDef) {
            ZoneDecryptor.decryptZoneObjects(header, reader);
        } else {
            ZoneDecryptor.decryptZoneMesh(header, reader);
        }
        reader.setPosition(currentPos);
    }

    /** Parses one known-type section, returning the (possibly changed) current directory. */
    private static DirectoryResource parseGraphSection(SectionHeader header, ByteReader workingReader,
            boolean zoneResourceDat, DirectoryResource currentDirectory) {
        switch (header.getSectionType()) {
            case S01_Directory -> {
                DirectoryResource directory = new DirectoryResource(
                        header.getSectionId(),
                        DatBinaryUtils.sectionTypeName(header),
                        header.getSectionStartPosition(),
                        header.getSectionSize(),
                        currentDirectory
                );
                currentDirectory.addChild(directory);
                return directory;
            }
            case S00_End -> {
                ResourceNode node = new EndSectionResource(
                        header.getSectionId(),
                        DatBinaryUtils.sectionTypeName(header),
                        header.getSectionStartPosition(),
                        header.getSectionSize()
                );
                currentDirectory.addChild(node);
                return currentDirectory.parent() != null ? currentDirectory.parent() : currentDirectory;
            }
            case S20_Texture -> {
                ResourceNode node = TextureSectionParser.parse(header, workingReader);
                if (node != null) {
                    currentDirectory.addChild(node);
                }
            }
            case S1C_ZoneDef -> {
                decryptZoneSection(header, workingReader);
                currentDirectory.addChild(ZoneSectionParser.parseZoneDef(header, workingReader));
            }
            case S2E_ZoneMesh -> {
                decryptZoneSection(header, workingReader);
                currentDirectory.addChild(ZoneSectionParser.parseZoneMesh(header, workingReader));
            }
            case S25_WeightedMesh ->
                    currentDirectory.addChild(SkeletonSectionParser.parseWeightedMesh(header, workingReader, zoneResourceDat));
            case S29_Skeleton ->
                    currentDirectory.addChild(SkeletonSectionParser.parseSkeleton(header, workingReader));
            case S2A_SkeletonMesh ->
                    currentDirectory.addChild(SkeletonSectionParser.parseSkeletonMesh(header, workingReader));
            case S2B_SkeletonAnimation ->
                    currentDirectory.addChild(SkeletonSectionParser.parseSkeletonAnimation(header, workingReader));
            case S19_ParticleKeyFrameData ->
                    currentDirectory.addChild(ParticleSectionParser.parseKeyFrame(header, workingReader));
            case S05_ParticleGenerator ->
                    currentDirectory.addChild(ParticleSectionParser.parseGenerator(header, workingReader));
            case S2F_Environment -> {
                ResourceNode node = ZoneSectionParser.parseEnvironment(header, workingReader);
                if (node != null) {
                    currentDirectory.addChild(node);
                }
            }
            default -> {
                // Skip unsupported sections in graph mode for now.
            }
        }
        return currentDirectory;
    }
}

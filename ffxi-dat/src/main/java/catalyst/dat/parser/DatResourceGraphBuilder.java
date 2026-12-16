package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.crypto.KeyTables;
import catalyst.dat.crypto.ZoneDecryptor;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.DatResourceGraph;
import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.EndSectionResource;
import catalyst.dat.model.ResourceNode;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private builder that constructs a {@link DatResourceGraph} across DAT sections.
 */
@Slf4j
final class DatResourceGraphBuilder {

    private static final int SECTION_HEADER_SIZE = 0x10;

    private DatResourceGraphBuilder() {
    }

    static DatResourceGraph build(ByteReader byteReader) {
        DirectoryResource root = new DirectoryResource("__root__", null, 0, 0, null);
        if (byteReader == null) {
            return new DatResourceGraph(root);
        }
        boolean zoneResourceDat = hasZoneSections(byteReader);
        ByteReader workingReader = DatBinaryUtils.copyReader(byteReader);
        DirectoryResource currentDirectory = root;

        while (workingReader.hasMore() && workingReader.remaining() >= SECTION_HEADER_SIZE) {
            int sectionStart = workingReader.getPosition();
            SectionHeader header = DatParser.readHeaderOrNull(workingReader);
            if (header == null) {
                if (!advancePastUnknownSection(workingReader, sectionStart)) {
                    break;
                }
                continue;
            }
            currentDirectory = tryParseSection(header, workingReader, zoneResourceDat, currentDirectory);
            if (!advancePastSection(workingReader, header)) {
                break;
            }
        }
        return new DatResourceGraph(root, byteReader.getResourceName());
    }

    private static boolean hasZoneSections(ByteReader byteReader) {
        return DatParser.parseSections(byteReader).stream()
                .anyMatch(header -> header.getSectionType() == SectionType.S1C_ZoneDef
                        || header.getSectionType() == SectionType.S2E_ZoneMesh);
    }

    private static boolean advancePastUnknownSection(ByteReader workingReader, int sectionStart) {
        int unknownNext = DatParser.peekNextSectionOffset(workingReader.getBytes(), sectionStart);
        log.debug("Skipping section with unknown type at 0x{}", Integer.toHexString(sectionStart));
        if (unknownNext <= sectionStart || unknownNext > workingReader.getBytes().length) {
            return false;
        }
        workingReader.setPosition(unknownNext);
        return true;
    }

    private static boolean advancePastSection(ByteReader workingReader, SectionHeader header) {
        int nextOffset = header.getNextSectionOffset();
        if (nextOffset <= header.getSectionStartPosition() || nextOffset > workingReader.getBytes().length) {
            return false;
        }
        workingReader.setPosition(nextOffset);
        return true;
    }

    private static DirectoryResource tryParseSection(SectionHeader header, ByteReader workingReader,
                                                     boolean zoneResourceDat, DirectoryResource currentDirectory) {
        try {
            return parseGraphSection(header, workingReader, zoneResourceDat, currentDirectory);
        } catch (RuntimeException e) {
            log.warn("[{}] Skipping malformed section at 0x{}: {}", header.getSectionId(),
                    Integer.toHexString(header.getSectionStartPosition()), e.toString());
            return currentDirectory;
        }
    }

    private static DirectoryResource parseGraphSection(SectionHeader header, ByteReader workingReader,
                                                       boolean zoneResourceDat, DirectoryResource currentDirectory) {
        return switch (header.getSectionType()) {
            case S01_Directory -> enterDirectory(header, currentDirectory);
            case S00_End -> exitDirectory(header, currentDirectory);
            case S20_Texture -> addIfPresent(currentDirectory, TextureSectionParser.parse(header, workingReader));
            case S1C_ZoneDef -> addZoneDef(header, workingReader, currentDirectory);
            case S2E_ZoneMesh -> addZoneMesh(header, workingReader, currentDirectory);
            case S25_WeightedMesh -> addNode(currentDirectory, SkeletonSectionParser.parseWeightedMesh(header, workingReader, zoneResourceDat));
            case S29_Skeleton -> addNode(currentDirectory, SkeletonSectionParser.parseSkeleton(header, workingReader));
            case S2A_SkeletonMesh -> addNode(currentDirectory, SkeletonSectionParser.parseSkeletonMesh(header, workingReader));
            case S2B_SkeletonAnimation -> addNode(currentDirectory, SkeletonSectionParser.parseSkeletonAnimation(header, workingReader));
            case S19_ParticleKeyFrameData -> addNode(currentDirectory, ParticleSectionParser.parseKeyFrame(header, workingReader));
            case S05_ParticleGenerator -> addNode(currentDirectory, ParticleSectionParser.parseGenerator(header, workingReader));
            case S2F_Environment -> addIfPresent(currentDirectory, ZoneSectionParser.parseEnvironment(header, workingReader));
            default -> currentDirectory;
        };
    }

    private static DirectoryResource enterDirectory(SectionHeader header, DirectoryResource currentDirectory) {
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

    private static DirectoryResource exitDirectory(SectionHeader header, DirectoryResource currentDirectory) {
        ResourceNode node = new EndSectionResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize()
        );
        currentDirectory.addChild(node);
        return currentDirectory.parent() != null ? currentDirectory.parent() : currentDirectory;
    }

    private static DirectoryResource addZoneDef(SectionHeader header, ByteReader workingReader,
                                                DirectoryResource currentDirectory) {
        decryptZoneSection(header, workingReader);
        currentDirectory.addChild(ZoneSectionParser.parseZoneDef(header, workingReader));
        return currentDirectory;
    }

    private static DirectoryResource addZoneMesh(SectionHeader header, ByteReader workingReader,
                                                 DirectoryResource currentDirectory) {
        decryptZoneSection(header, workingReader);
        currentDirectory.addChild(ZoneSectionParser.parseZoneMesh(header, workingReader));
        return currentDirectory;
    }

    private static DirectoryResource addNode(DirectoryResource currentDirectory, ResourceNode node) {
        currentDirectory.addChild(node);
        return currentDirectory;
    }

    private static DirectoryResource addIfPresent(DirectoryResource currentDirectory, ResourceNode node) {
        if (node != null) {
            currentDirectory.addChild(node);
        }
        return currentDirectory;
    }

    private static void decryptZoneSection(SectionHeader header, ByteReader reader) {
        KeyTables.keyTable1At(0);
        int currentPos = reader.getPosition();
        if (header.getSectionType() == SectionType.S1C_ZoneDef) {
            ZoneDecryptor.decryptZoneObjects(header, reader);
        } else {
            ZoneDecryptor.decryptZoneMesh(header, reader);
        }
        reader.setPosition(currentPos);
    }
}

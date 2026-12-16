package catalyst.dat.parser;


import catalyst.dat.io.ByteReader;
import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.model.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private parser for zone DAT sections:
 * {@link SectionType#S1C_ZoneDef}, {@link SectionType#S2E_ZoneMesh},
 * and {@link SectionType#S2F_Environment}.
 */
@Slf4j
final class ZoneSectionParser {

    /** Maximum nesting of zone space-partition nodes accepted from untrusted data. */
    static final int MAX_SPACE_TREE_DEPTH = ZoneSpacePartitionParser.MAX_SPACE_TREE_DEPTH;

    private ZoneSectionParser() {
    }

    static ZoneDefResource parseZoneDef(SectionHeader header, ByteReader byteReader) {
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        byteReader.setPosition(header.getDataStartPosition());
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x20, "zone definition header", header.getSectionId());
        int decryptInfo = byteReader.next32();
        int keyNodeData = byteReader.next32();
        int nodeCount = keyNodeData & 0x00FFFFFF;
        int keyIndex = (keyNodeData >>> 24) & 0xFF;
        int collisionMeshOffset = byteReader.next32();
        int zoneBlocksX = byteReader.next8();
        int zoneBlocksZ = byteReader.next8();
        int blockWidth = byteReader.next8();
        int blockLength = byteReader.next8();
        int spacePartitioningTreeOffset = byteReader.next32();
        int cullingTablesOffset = byteReader.next32();
        int pointLightOffset = byteReader.next32();
        int unknownHeaderValue = byteReader.next32();
        int zoneObjectsOffset = byteReader.getPosition();

        byteReader.setPosition(cullingTablesOffset + header.getDataStartPosition());
        ZoneCullingTables zoneCullingTables = parseZoneCullingTables(byteReader, sectionEnd, header.getSectionId());

        byteReader.setPosition(zoneObjectsOffset);
        List<ZoneObject> zoneObjects = parseZoneObjects(byteReader, sectionEnd, nodeCount, zoneCullingTables.offsetToIndex());

        byteReader.setPosition(spacePartitioningTreeOffset + header.getDataStartPosition());
        ZoneSpacePartitionNode spacePartitioningTreeRoot = ZoneSpacePartitionParser.parseTree(byteReader, sectionEnd, header);

        byteReader.setPosition(pointLightOffset + header.getDataStartPosition());
        List<String> pointLightLinks = readZonePointLights(byteReader, sectionEnd, header.getSectionId());

        ZoneCollisionData collisionData = tryParseCollisionData(header, byteReader, sectionEnd,
                collisionMeshOffset, zoneBlocksX, zoneBlocksZ, blockWidth, blockLength);

        return new ZoneDefResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(), header.getSectionSize(),
                decryptInfo, unknownHeaderValue, nodeCount, keyIndex, zoneObjects,
                collisionMeshOffset, zoneBlocksX, zoneBlocksZ, blockWidth, blockLength,
                blockWidth / 4, blockLength / 4,
                spacePartitioningTreeOffset, cullingTablesOffset, pointLightOffset,
                zoneCullingTables.tables(), spacePartitioningTreeRoot, pointLightLinks, collisionData
        );
    }

    private static ZoneCollisionData tryParseCollisionData(SectionHeader header, ByteReader byteReader, int sectionEnd,
                                                           int collisionMeshOffset, int zoneBlocksX, int zoneBlocksZ,
                                                           int blockWidth, int blockLength) {
        if (collisionMeshOffset <= 0 || header.getDataStartPosition() + collisionMeshOffset >= sectionEnd) {
            return null;
        }
        try {
            return ZoneDefParser.parseCollisionMeshSection(
                    new ByteReader(byteReader.getBytes()),
                    header.getDataStartPosition(), sectionEnd, collisionMeshOffset,
                    zoneBlocksX, zoneBlocksZ, blockWidth, blockLength
            );
        } catch (Exception e) {
            log.warn("Failed to parse collision mesh for {}: {}", header.getSectionId(), e.getMessage());
            return null;
        }
    }

    private static List<ZoneObject> parseZoneObjects(ByteReader byteReader, int sectionEnd, int nodeCount,
            Map<Integer, Integer> cullingTableIndicesByOffset) {
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, nodeCount, 0x64, "zone objects", "ZoneDef");
        List<ZoneObject> zoneObjects = new ArrayList<>(nodeCount);
        for (int i = 0; i < nodeCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x64, "zone object", "ZoneDef");
            zoneObjects.add(readZoneObject(byteReader, sectionEnd, i, cullingTableIndicesByOffset));
        }
        return zoneObjects;
    }

    private static ZoneObject readZoneObject(ByteReader byteReader, int sectionEnd, int index,
                                             Map<Integer, Integer> cullingTableIndicesByOffset) {
        String id = DatBinaryUtils.readTrimmedFixedString(byteReader, sectionEnd, 0x10);
        float posX = byteReader.nextFloat();
        float posY = byteReader.nextFloat();
        float posZ = byteReader.nextFloat();
        float rotX = byteReader.nextFloat();
        float rotY = byteReader.nextFloat();
        float rotZ = byteReader.nextFloat();
        float scaleX = byteReader.nextFloat();
        float scaleY = byteReader.nextFloat();
        float scaleZ = byteReader.nextFloat();
        String effectLink = DatBinaryUtils.readTrimmedFixedString(byteReader, sectionEnd, 4);
        float highDefThreshold = byteReader.nextFloat();
        float midDefThreshold = byteReader.nextFloat();
        float lowDefThreshold = byteReader.nextFloat();
        int flags0 = byteReader.next8();
        int flags1 = byteReader.next8();
        int flags2 = byteReader.next8();
        int flags3 = byteReader.next8();
        int cullingTableOffset = byteReader.next32();
        String environmentLink = DatBinaryUtils.readTrimmedFixedString(byteReader, sectionEnd, 4);
        int rawFileIdLink = byteReader.next32();
        int pointLight0 = mapZonePointLight(byteReader.next32());
        int pointLight1 = mapZonePointLight(byteReader.next32());
        int pointLight2 = mapZonePointLight(byteReader.next32());
        int pointLight3 = mapZonePointLight(byteReader.next32());
        int cullingTableIndex = cullingTableOffset == 0 ? -1
                : cullingTableIndicesByOffset.getOrDefault(cullingTableOffset, -1);
        return new ZoneObject(
                index, id, posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ,
                effectLink, highDefThreshold, midDefThreshold, lowDefThreshold,
                flags0, flags1, flags2, flags3, cullingTableIndex, environmentLink,
                rawFileIdLink == 0 ? -1 : rawFileIdLink,
                pointLight0, pointLight1, pointLight2, pointLight3
        );
    }

    private static int mapZonePointLight(int index) {
        return index > 0 ? index - 1 : -1;
    }

    private static ZoneCullingTables parseZoneCullingTables(ByteReader byteReader, int sectionEnd, String sectionId) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "zone culling tables header", sectionId);
        int indexTableCount = byteReader.next32();
        if (indexTableCount == 0) {
            DatBinaryUtils.expectZero(byteReader.next32(), sectionId, "zone culling tables");
            return new ZoneCullingTables(List.of(), Map.of());
        }
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, indexTableCount, 4, "zone culling tables", sectionId);
        List<List<Integer>> tables = new ArrayList<>(indexTableCount);
        Map<Integer, Integer> offsetToIndex = new HashMap<>();
        for (int i = 0; i < indexTableCount; i++) {
            offsetToIndex.put(byteReader.getPosition(), i);
            tables.add(readSingleCullingTable(byteReader, sectionEnd, sectionId));
        }
        return new ZoneCullingTables(tables, Map.copyOf(offsetToIndex));
    }

    private static List<Integer> readSingleCullingTable(ByteReader byteReader, int sectionEnd, String sectionId) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone culling table", sectionId);
        int count = byteReader.next32();
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, count, 4, "zone culling table entries", sectionId);
        List<Integer> table = new ArrayList<>(count);
        for (int j = 0; j < count; j++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone culling table entry", sectionId);
            table.add(byteReader.next32());
        }
        return List.copyOf(table);
    }

    private static List<String> readZonePointLights(ByteReader byteReader, int sectionEnd, String sectionId) {
        List<String> pointLightLinks = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone point light id", sectionId);
            String idLink = byteReader.nextString(4);
            if (DatBinaryUtils.isZeroString(idLink)) {
                break;
            }
            pointLightLinks.add(idLink);
            for (int j = 0; j < 0x12; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone point light reserved entry", sectionId);
                DatBinaryUtils.expectZero(byteReader.next32(), sectionId, "zone point light reserved entry");
            }
        }
        return pointLightLinks;
    }

    static ZoneMeshResource parseZoneMesh(SectionHeader header, ByteReader byteReader) {
        return ZoneMeshSectionParser.parseZoneMesh(header, byteReader);
    }

    static ZoneEnvironmentResource parseEnvironment(SectionHeader header, ByteReader byteReader) {
        int dataStart = header.getDataStartPosition();
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        if (dataStart < 0 || (long) dataStart + ZoneEnvironmentResource.PAYLOAD_SIZE > sectionEnd) {
            log.debug("[{}] Skipping truncated S2F_Environment section at 0x{}",
                    header.getSectionId(), Integer.toHexString(header.getSectionStartPosition()));
            return null;
        }
        byteReader.setPosition(dataStart);
        int flags = byteReader.next8();
        byteReader.setPosition(dataStart + 0x0C);
        ZoneEnvironmentResource.LightGroup actorGroup = readEnvironmentLightGroup(byteReader);
        byteReader.setPosition(dataStart + 0x2C);
        ZoneEnvironmentResource.LightGroup bgGroup = readEnvironmentLightGroup(byteReader);
        byteReader.setPosition(dataStart + 0x4C);
        int clearR = byteReader.next8();
        int clearG = byteReader.next8();
        int clearB = byteReader.next8();
        int clearA = byteReader.next8();
        byteReader.setPosition(dataStart + 0x58);
        float drawDist = byteReader.nextFloat();
        byteReader.setPosition(dataStart + 0x5E);
        int b5e = byteReader.next8();
        int b5f = byteReader.next8();
        byteReader.setPosition(dataStart + 0x68);
        float skyRadius = byteReader.nextFloat();
        byteReader.setPosition(dataStart + 0x6C);
        int[] skyRgba = readUnsignedBytes(byteReader, ZoneEnvironmentResource.SKY_SLICE_COUNT * 4);
        byteReader.setPosition(dataStart + 0x8C);
        float[] skyStops = byteReader.nextFloat(ZoneEnvironmentResource.SKY_SLICE_COUNT);

        return new ZoneEnvironmentResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(), header.getSectionSize(),
                flags, actorGroup, bgGroup, clearR, clearG, clearB, clearA,
                drawDist, b5e > 2, b5e | (b5f << 8), skyRadius, skyRgba, skyStops
        );
    }

    private static int[] readUnsignedBytes(ByteReader byteReader, int count) {
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = byteReader.next8();
        }
        return out;
    }

    private static ZoneEnvironmentResource.LightGroup readEnvironmentLightGroup(ByteReader byteReader) {
        return new ZoneEnvironmentResource.LightGroup(
                byteReader.next8(), byteReader.next8(), byteReader.next8(), byteReader.next8(),
                byteReader.next8(), byteReader.next8(), byteReader.next8(), byteReader.next8(),
                byteReader.next8(), byteReader.next8(), byteReader.next8(), byteReader.next8(),
                byteReader.next8(), byteReader.next8(), byteReader.next8(), byteReader.next8(),
                byteReader.nextFloat(), byteReader.nextFloat(), byteReader.nextFloat()
        );
    }

    private record ZoneCullingTables(List<List<Integer>> tables, Map<Integer, Integer> offsetToIndex) {
    }
}

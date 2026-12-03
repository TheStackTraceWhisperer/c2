package com.ffxi.parser;

import com.example.asset.collision.CollisionMap;
import com.example.asset.parser.ZoneDefParser;
import com.example.asset.reader.DatByteReader;
import com.ffxi.io.ByteReader;
import com.ffxi.model.*;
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
    static final int MAX_SPACE_TREE_DEPTH = 64;

    /** Smallest serialized space-partition node: 8 vectors + 6 dwords. */
    private static final int MIN_SPACE_NODE_BYTES = 8 * 12 + 24;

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
        int subBlocksX = blockWidth / 4;
        int subBlocksZ = blockLength / 4;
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
        int[] nodeBudget = {2 * (Math.max(0, sectionEnd - header.getDataStartPosition()) / MIN_SPACE_NODE_BYTES) + 16};
        ZoneSpacePartitionNode spacePartitioningTreeRoot = parseZoneSpacePartitionNode(byteReader, sectionEnd, header,
                zoneCullingTables.offsetToIndex(), 0, nodeBudget);

        byteReader.setPosition(pointLightOffset + header.getDataStartPosition());
        List<String> pointLightLinks = readZonePointLights(byteReader, sectionEnd, header.getSectionId());

        CollisionMap collisionMap = null;
        if (collisionMeshOffset > 0) {
            int absCollOffset = header.getDataStartPosition() + collisionMeshOffset;
            if (absCollOffset < sectionEnd) {
                try {
                    collisionMap = ZoneDefParser.parseCollisionMeshSection(
                            new DatByteReader(byteReader.getBytes()),
                            header.getDataStartPosition(),
                            sectionEnd,
                            collisionMeshOffset,
                            zoneBlocksX,
                            zoneBlocksZ,
                            blockWidth,
                            blockLength
                    );
                } catch (Exception e) {
                    log.warn("Failed to parse collision mesh for {}: {}", header.getSectionId(), e.getMessage());
                }
            }
        }

        return new ZoneDefResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                decryptInfo,
                unknownHeaderValue,
                nodeCount,
                keyIndex,
                zoneObjects,
                collisionMeshOffset,
                zoneBlocksX,
                zoneBlocksZ,
                blockWidth,
                blockLength,
                subBlocksX,
                subBlocksZ,
                spacePartitioningTreeOffset,
                cullingTablesOffset,
                pointLightOffset,
                zoneCullingTables.tables(),
                spacePartitioningTreeRoot,
                pointLightLinks,
                collisionMap
        );
    }

    private static List<ZoneObject> parseZoneObjects(ByteReader byteReader, int sectionEnd, int nodeCount,
            Map<Integer, Integer> cullingTableIndicesByOffset) {
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, nodeCount, 0x64, "zone objects", "ZoneDef");
        List<ZoneObject> zoneObjects = new ArrayList<>(nodeCount);
        for (int i = 0; i < nodeCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x64, "zone object", "ZoneDef");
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
            zoneObjects.add(new ZoneObject(
                    i,
                    id,
                    posX,
                    posY,
                    posZ,
                    rotX,
                    rotY,
                    rotZ,
                    scaleX,
                    scaleY,
                    scaleZ,
                    effectLink,
                    highDefThreshold,
                    midDefThreshold,
                    lowDefThreshold,
                    flags0,
                    flags1,
                    flags2,
                    flags3,
                    cullingTableIndex,
                    environmentLink,
                    rawFileIdLink == 0 ? -1 : rawFileIdLink,
                    pointLight0,
                    pointLight1,
                    pointLight2,
                    pointLight3
            ));
        }
        return zoneObjects;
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
            int offset = byteReader.getPosition();
            offsetToIndex.put(offset, i);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone culling table", sectionId);
            int currentTableCount = byteReader.next32();
            DatBinaryUtils.requireCountFits(byteReader, sectionEnd, currentTableCount, 4, "zone culling table entries", sectionId);
            List<Integer> table = new ArrayList<>(currentTableCount);
            for (int j = 0; j < currentTableCount; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone culling table entry", sectionId);
                table.add(byteReader.next32());
            }
            tables.add(List.copyOf(table));
        }
        return new ZoneCullingTables(tables, Map.copyOf(offsetToIndex));
    }

    private static ZoneSpacePartitionNode parseZoneSpacePartitionNode(ByteReader byteReader, int sectionEnd,
            SectionHeader header, Map<Integer, Integer> cullingTableIndicesByOffset, int depth,
            int[] nodeBudget) {
        if (depth > MAX_SPACE_TREE_DEPTH) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Zone space tree deeper than "
                    + MAX_SPACE_TREE_DEPTH);
        }
        if (--nodeBudget[0] < 0) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Zone space tree has too many nodes (cycle?)");
        }
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 12, "zone space tree vector", header.getSectionId());
            Vec3f point = DatBinaryUtils.readVec3f(byteReader);
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 24, "zone space tree node header", header.getSectionId());
        int idxRef = byteReader.next32();
        int indexCount = byteReader.next32();
        boolean leafNode = indexCount > 0;
        int idxFileRef = leafNode ? idxRef + header.getDataStartPosition() : 0;
        int[] childOffsets = new int[4];
        for (int i = 0; i < 4; i++) {
            childOffsets[i] = byteReader.next32();
        }
        DatBinaryUtils.expectZero(byteReader.next32(), header.getSectionId(), "zone space tree");
        DatBinaryUtils.expectZero(byteReader.next32(), header.getSectionId(), "zone space tree");

        List<ZoneSpacePartitionNode> children = new ArrayList<>(4);
        for (int childOffset : childOffsets) {
            if (childOffset == 0) {
                children.add(null);
                continue;
            }
            byteReader.setPosition(childOffset + header.getDataStartPosition());
            children.add(parseZoneSpacePartitionNode(byteReader, sectionEnd, header, cullingTableIndicesByOffset, depth + 1,
                    nodeBudget));
        }

        List<Integer> containedObjects = new ArrayList<>();
        if (leafNode) {
            byteReader.setPosition(idxFileRef);
            DatBinaryUtils.requireCountFits(byteReader, sectionEnd, indexCount, 4, "zone leaf object indices", header.getSectionId());
            for (int i = 0; i < indexCount; i++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone leaf object index", header.getSectionId());
                containedObjects.add(byteReader.next32());
            }
        }

        return new ZoneSpacePartitionNode(
                leafNode,
                List.copyOf(containedObjects),
                new ZoneSpacePartitionBounds(minX, minY, minZ, maxX, maxY, maxZ),
                children
        );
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
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);

        // Mirror XIM ZoneMeshSection.read() exactly:
        // offsetFromDataStart → read decryptInfo(4) + keyConfigData(4) + unkString(8) + name(16) = 0x20 bytes
        byteReader.setPosition(header.getDataStartPosition());
        // metadata low 24 bits = totalSize, high 8 bits = mode.
        // Read defensively: if we can't read 4 bytes the section is truncated.
        boolean metadataValid = DatBinaryUtils.canRead(byteReader, sectionEnd, 4);
        int metadata = metadataValid ? byteReader.next32() : 0;
        // Use unsigned extraction — mode occupies the high byte and could be >= 0x80
        int totalSize = metadataValid ? (metadata & 0x00FFFFFF) : -1;
        int mode = metadataValid ? ((metadata >>> 24) & 0xFF) : -1;

        // XIM reference: val configData = keyConfigData and 0x000000FF
        //   meshTypeFlag = configData and 0x1  → 0=TriMesh, 1=TriStrip
        //   vertexBlendEnabled = (configData and 0x2) != 0
        // The full int32 keyConfigData may have its high bit set (e.g. 0x8232C201),
        // which would make it negative in Java. Do NOT use ">= 0" to guard against
        // the read-failed sentinel; instead check canRead() first, then mask to low byte.
        boolean keyConfigValid = DatBinaryUtils.canRead(byteReader, sectionEnd, 4);
        int keyConfigData = keyConfigValid ? byteReader.next32() : 0;
        // Only the low byte is the config byte (meshType + vertexBlend flags)
        int configByte = keyConfigData & 0xFF;
        boolean meshTypeIsStrip = (configByte & 0x1) != 0;
        boolean vertexBlendEnabled = (configByte & 0x2) != 0;
        boolean secondPassFlag = false; // determined by decryptor; keep for header compat

        // skip 8-byte author string + 16-byte name = 24 bytes to reach defStart
        if (DatBinaryUtils.canRead(byteReader, sectionEnd, 24)) {
            byteReader.setPosition(byteReader.getPosition() + 8); // unkString
        }
        // XIM: name = byteReader.nextString(0x10).trimEnd()
        String meshName = DatBinaryUtils.readTrimmedFixedString(byteReader, sectionEnd, 0x10);
        if (meshName.isEmpty()) meshName = header.getSectionId() != null ? header.getSectionId().trim() : "";

        // defStart = byteReader.position = dataStartPosition + 0x20
        int defStart = byteReader.getPosition();

        List<ZoneMeshChunk> meshChunks = new ArrayList<>();
        List<ZoneMeshChunk> collisionChunks = new ArrayList<>();

        // Minimum section: meshCount0(4) + bbox0(6*4=24) + dataOffset(4) = 0x20 bytes
        if (defStart + 0x20 > sectionEnd) {
            throw new IllegalStateException("Section too short for header at " + header.getSectionId());
        }

        int meshCount0 = byteReader.next32();
        // boundingBox0: 6 floats
        for (int i = 0; i < 6; i++) byteReader.nextFloat();

        // XIM: val section1DataStart = defStart + byteReader.next32()
        int dataOffset = byteReader.next32();
        int section1DataStart = defStart + dataOffset;
        log.debug("[ZONE-PARSE] meshCount0={} dataOffset=0x{} defStart=0x{} section1DataStart=0x{}",
                meshCount0, Integer.toHexString(dataOffset), Integer.toHexString(defStart),
                Integer.toHexString(section1DataStart));

        // "hit"-type models: meshCount0 == 0 → no mesh data
        // XIM: throws if not at sectionEnd
        if (meshCount0 == 0) {
            if (byteReader.getPosition() != sectionEnd) {
                throw new IllegalStateException("Expected to be at section end after hit-model header");
            }
            return buildZoneMeshResource(header, mode, totalSize, -1, secondPassFlag, meshName, meshChunks, collisionChunks);
        }

        int meshCount1 = byteReader.next32();
        // boundingBox1: 6 floats
        for (int i = 0; i < 6; i++) byteReader.nextFloat();
        byteReader.next32(); // unknown

        // XIM: throws if position != section1DataStart
        if (byteReader.getPosition() != section1DataStart) {
            throw new IllegalStateException("Position " + byteReader.getPosition() + " != section1DataStart " + section1DataStart);
        }

        for (int meshIndex = 0; meshIndex < meshCount1; meshIndex++) {
            ZoneMeshChunkParseResult result = parseZoneMeshChunk(byteReader, byteReader.getPosition(), sectionEnd,
                    vertexBlendEnabled, meshTypeIsStrip);
            if (result == null) {
                throw new IllegalStateException("Null mesh chunk at index " + meshIndex);
            }
            // align to 4-byte boundary after each mesh (XIM: byteReader.align0x04())
            int aligned = (result.nextOffset() + 3) & ~3;
            meshChunks.add(result.chunk());
            byteReader.setPosition(aligned);
        }

        return buildZoneMeshResource(header, mode, totalSize, -1, secondPassFlag, meshName, meshChunks, collisionChunks);
    }

    private static ZoneMeshResource buildZoneMeshResource(SectionHeader header, int mode, int totalSize,
            int keyIndex, boolean secondPassFlag, String meshName,
            List<ZoneMeshChunk> meshChunks, List<ZoneMeshChunk> collisionChunks) {
        return new ZoneMeshResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                mode,
                totalSize,
                keyIndex,
                secondPassFlag,
                meshName,
                meshChunks,
                collisionChunks
        );
    }

    private static ZoneMeshChunkParseResult parseZoneMeshChunk(ByteReader byteReader, int meshOffset,
            int sectionEnd, boolean sectionVertexBlend, boolean sectionIsTriStrip) {
        if (meshOffset + 0x14 > sectionEnd) {
            throw new IllegalStateException("Mesh chunk at " + meshOffset + " extends past section end " + sectionEnd);
        }

        byteReader.setPosition(meshOffset);
        // XIM: val textureName = byteReader.nextString(0x10) — no trimming
        String textureName = byteReader.nextString(0x10);
        int numVerts = byteReader.next16();
        int meshFlags = byteReader.next16();

        // XIM: blendEnabled (flags & 0x8000) = render alpha blend state (not vertex layout)
        //      backFaceCulling = (flags & 0x2000) == 0
        //      vertexBlendEnabled (from section keyConfigData & 0x2) = vertex layout (3 vs 2 positions)
        boolean renderBlend = (meshFlags & 0x8000) != 0;
        boolean invertCull = (meshFlags & 0x2000) != 0;
        // Use section-level flag for vertex layout; stride: blend=48, non-blend=36
        int vertexStride = sectionVertexBlend ? 48 : 36;

        if ((long) byteReader.getPosition() + ((long) numVerts * vertexStride) > sectionEnd) {
            throw new IllegalStateException("Vertex data for " + numVerts + " verts (stride " + vertexStride + ") extends past section end");
        }

        List<ZoneMeshVertex> vertices = new ArrayList<>(numVerts);
        for (int vertexIndex = 0; vertexIndex < numVerts; vertexIndex++) {
            float px = byteReader.nextFloat();
            float py = byteReader.nextFloat();
            float pz = byteReader.nextFloat();
            float p1x = 0f, p1y = 0f, p1z = 0f;
            if (sectionVertexBlend) {
                p1x = byteReader.nextFloat();
                p1y = byteReader.nextFloat();
                p1z = byteReader.nextFloat();
            }
            float nx = byteReader.nextFloat();
            float ny = byteReader.nextFloat();
            float nz = byteReader.nextFloat();
            int colorB = byteReader.next8();
            int colorG = byteReader.next8();
            int colorR = byteReader.next8();
            int colorA = byteReader.next8();
            float u = byteReader.nextFloat();
            float v = byteReader.nextFloat();
            vertices.add(new ZoneMeshVertex(px, py, pz, p1x, p1y, p1z, nx, ny, nz, colorB, colorG, colorR, colorA, u, v));
        }

        // XIM: val numIndicies = byteReader.next16(); val unk1 = byteReader.next16()
        int numIndices = byteReader.next16();
        byteReader.next16(); // unk1

        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, numIndices, 2, "zone mesh indices", "ZoneMesh");
        List<Integer> indices = new ArrayList<>(numIndices);
        for (int i = 0; i < numIndices; i++) {
            indices.add(byteReader.next16());
        }

        return new ZoneMeshChunkParseResult(
                new ZoneMeshChunk(textureName, renderBlend, invertCull, sectionIsTriStrip, vertices, indices),
                byteReader.getPosition()
        );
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

        byteReader.setPosition(dataStart + 0x5C);
        byteReader.next8();
        byteReader.next8();
        int b5e = byteReader.next8();
        int b5f = byteReader.next8();
        boolean hasDome = b5e > 2;
        int spokeCount = b5e | (b5f << 8);

        byteReader.setPosition(dataStart + 0x68);
        float skyRadius = byteReader.nextFloat();

        byteReader.setPosition(dataStart + 0x6C);
        int[] skyRgba = new int[ZoneEnvironmentResource.SKY_SLICE_COUNT * 4];
        for (int i = 0; i < skyRgba.length; i++) {
            skyRgba[i] = byteReader.next8();
        }

        byteReader.setPosition(dataStart + 0x8C);
        float[] skyStops = new float[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        for (int i = 0; i < skyStops.length; i++) {
            skyStops[i] = byteReader.nextFloat();
        }

        return new ZoneEnvironmentResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                flags,
                actorGroup,
                bgGroup,
                clearR,
                clearG,
                clearB,
                clearA,
                drawDist,
                hasDome,
                spokeCount,
                skyRadius,
                skyRgba,
                skyStops
        );
    }

    private static ZoneEnvironmentResource.LightGroup readEnvironmentLightGroup(ByteReader byteReader) {
        int sunR = byteReader.next8();
        int sunG = byteReader.next8();
        int sunB = byteReader.next8();
        int sunA = byteReader.next8();
        int moonR = byteReader.next8();
        int moonG = byteReader.next8();
        int moonB = byteReader.next8();
        int moonA = byteReader.next8();
        int ambientR = byteReader.next8();
        int ambientG = byteReader.next8();
        int ambientB = byteReader.next8();
        int ambientA = byteReader.next8();
        int fogR = byteReader.next8();
        int fogG = byteReader.next8();
        int fogB = byteReader.next8();
        int fogA = byteReader.next8();
        float fogEnd = byteReader.nextFloat();
        float fogStart = byteReader.nextFloat();
        float lightScale = byteReader.nextFloat();
        return new ZoneEnvironmentResource.LightGroup(
                sunR, sunG, sunB, sunA,
                moonR, moonG, moonB, moonA,
                ambientR, ambientG, ambientB, ambientA,
                fogR, fogG, fogB, fogA,
                fogEnd, fogStart, lightScale
        );
    }

    private record ZoneCullingTables(List<List<Integer>> tables, Map<Integer, Integer> offsetToIndex) {
    }

    private record ZoneMeshChunkParseResult(ZoneMeshChunk chunk, int nextOffset) {
    }
}

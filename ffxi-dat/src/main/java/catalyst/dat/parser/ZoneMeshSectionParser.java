package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.ZoneMeshChunk;
import catalyst.dat.model.ZoneMeshResource;
import catalyst.dat.model.ZoneMeshVertex;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for {@link SectionType#S2E_ZoneMesh} sections.
 */
@Slf4j
final class ZoneMeshSectionParser {

    private ZoneMeshSectionParser() {
    }

    static ZoneMeshResource parseZoneMesh(SectionHeader header, ByteReader byteReader) {
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        byteReader.setPosition(header.getDataStartPosition());
        boolean metadataValid = DatBinaryUtils.canRead(byteReader, sectionEnd, 4);
        int metadata = metadataValid ? byteReader.next32() : 0;
        int totalSize = metadataValid ? (metadata & 0x00FFFFFF) : -1;
        int mode = metadataValid ? ((metadata >>> 24) & 0xFF) : -1;

        boolean keyConfigValid = DatBinaryUtils.canRead(byteReader, sectionEnd, 4);
        int keyConfigData = keyConfigValid ? byteReader.next32() : 0;
        int configByte = keyConfigData & 0xFF;
        boolean meshTypeIsStrip = (configByte & 0x1) != 0;
        boolean vertexBlendEnabled = (configByte & 0x2) != 0;

        String meshName = readMeshName(header, byteReader, sectionEnd);
        int defStart = byteReader.getPosition();
        if (defStart + 0x20 > sectionEnd) {
            throw new IllegalStateException("Section too short for header at " + header.getSectionId());
        }

        int meshCount0 = byteReader.next32();
        skipFloats(byteReader, 6);
        int section1DataStart = defStart + byteReader.next32();
        if (meshCount0 == 0) {
            if (byteReader.getPosition() != sectionEnd) {
                throw new IllegalStateException("Expected to be at section end after hit-model header");
            }
            return buildResource(header, mode, totalSize, meshName, List.of());
        }

        List<ZoneMeshChunk> chunks = readMeshChunks(byteReader, sectionEnd, section1DataStart,
                vertexBlendEnabled, meshTypeIsStrip);
        return buildResource(header, mode, totalSize, meshName, chunks);
    }

    private static String readMeshName(SectionHeader header, ByteReader byteReader, int sectionEnd) {
        if (DatBinaryUtils.canRead(byteReader, sectionEnd, 24)) {
            byteReader.setPosition(byteReader.getPosition() + 8);
        }
        String meshName = DatBinaryUtils.readTrimmedFixedString(byteReader, sectionEnd, 0x10);
        if (meshName.isEmpty() && header.getSectionId() != null) {
            return header.getSectionId().trim();
        }
        return meshName;
    }

    private static void skipFloats(ByteReader byteReader, int count) {
        for (int i = 0; i < count; i++) {
            byteReader.nextFloat();
        }
    }

    private static List<ZoneMeshChunk> readMeshChunks(ByteReader byteReader, int sectionEnd, int section1DataStart,
                                                      boolean vertexBlendEnabled, boolean meshTypeIsStrip) {
        int meshCount1 = byteReader.next32();
        skipFloats(byteReader, 6);
        byteReader.next32();
        if (byteReader.getPosition() != section1DataStart) {
            throw new IllegalStateException("Position " + byteReader.getPosition() + " != section1DataStart " + section1DataStart);
        }
        List<ZoneMeshChunk> meshChunks = new ArrayList<>();
        for (int meshIndex = 0; meshIndex < meshCount1; meshIndex++) {
            ZoneMeshChunk chunk = parseChunk(byteReader, sectionEnd, vertexBlendEnabled, meshTypeIsStrip);
            int aligned = (byteReader.getPosition() + 3) & ~3;
            meshChunks.add(chunk);
            byteReader.setPosition(aligned);
        }
        return meshChunks;
    }

    private static ZoneMeshChunk parseChunk(ByteReader byteReader, int sectionEnd,
                                            boolean sectionVertexBlend, boolean sectionIsTriStrip) {
        int meshOffset = byteReader.getPosition();
        if (meshOffset + 0x14 > sectionEnd) {
            throw new IllegalStateException("Mesh chunk at " + meshOffset + " extends past section end " + sectionEnd);
        }
        String textureName = byteReader.nextString(0x10);
        int numVerts = byteReader.next16();
        int meshFlags = byteReader.next16();
        boolean renderBlend = (meshFlags & 0x8000) != 0;
        boolean invertCull = (meshFlags & 0x2000) != 0;
        int vertexStride = sectionVertexBlend ? 48 : 36;
        if ((long) byteReader.getPosition() + ((long) numVerts * vertexStride) > sectionEnd) {
            throw new IllegalStateException("Vertex data for " + numVerts + " verts (stride " + vertexStride + ") extends past section end");
        }
        List<ZoneMeshVertex> vertices = readVertices(byteReader, numVerts, sectionVertexBlend);
        int numIndices = byteReader.next16();
        byteReader.next16();
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, numIndices, 2, "zone mesh indices", "ZoneMesh");
        List<Integer> indices = new ArrayList<>(numIndices);
        for (int i = 0; i < numIndices; i++) {
            indices.add(byteReader.next16());
        }
        return new ZoneMeshChunk(textureName, renderBlend, invertCull, sectionIsTriStrip, vertices, indices);
    }

    private static List<ZoneMeshVertex> readVertices(ByteReader byteReader, int numVerts, boolean sectionVertexBlend) {
        List<ZoneMeshVertex> vertices = new ArrayList<>(numVerts);
        for (int vertexIndex = 0; vertexIndex < numVerts; vertexIndex++) {
            float px = byteReader.nextFloat();
            float py = byteReader.nextFloat();
            float pz = byteReader.nextFloat();
            float p1x = sectionVertexBlend ? byteReader.nextFloat() : 0f;
            float p1y = sectionVertexBlend ? byteReader.nextFloat() : 0f;
            float p1z = sectionVertexBlend ? byteReader.nextFloat() : 0f;
            float nx = byteReader.nextFloat();
            float ny = byteReader.nextFloat();
            float nz = byteReader.nextFloat();
            int colorB = byteReader.next8();
            int colorG = byteReader.next8();
            int colorR = byteReader.next8();
            int colorA = byteReader.next8();
            float u = byteReader.nextFloat();
            float v = byteReader.nextFloat();
            vertices.add(new ZoneMeshVertex(px, py, pz, p1x, p1y, p1z, nx, ny, nz,
                    colorB, colorG, colorR, colorA, u, v));
        }
        return vertices;
    }

    private static ZoneMeshResource buildResource(SectionHeader header, int mode, int totalSize,
                                                  String meshName, List<ZoneMeshChunk> meshChunks) {
        return new ZoneMeshResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                mode,
                totalSize,
                -1,
                false,
                meshName,
                meshChunks,
                List.of()
        );
    }
}

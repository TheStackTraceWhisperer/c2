package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.SkeletonMeshClothLink;
import catalyst.dat.model.SkeletonMeshClothLinkVertex;
import catalyst.dat.model.SkeletonMeshClothProperties;
import catalyst.dat.model.SkeletonMeshJointRef;
import catalyst.dat.model.SkeletonMeshMesh;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonMeshVertex;
import catalyst.dat.model.Vec3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for {@link SectionType#S2A_SkeletonMesh} headers, joints, vertices, and cloth data.
 */
final class SkeletonMeshSectionParser {

    private SkeletonMeshSectionParser() {
    }

    static SkeletonMeshResource parseSkeletonMesh(SectionHeader header, ByteReader byteReader) {
        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        int dataStart = header.getDataStartPosition();
        byteReader.setPosition(dataStart);

        SkeletonMeshHeader meshHeader = readSkeletonMeshHeader(byteReader, header, sectionEnd, dataStart);
        SkeletonMeshClothProperties clothProperties = meshHeader.clothEffect()
                ? parseSkeletonMeshClothData(byteReader, header, sectionEnd)
                : null;
        List<Integer> joints = readSkeletonMeshJoints(
                byteReader, header, sectionEnd, meshHeader.jointArrayOffset(), meshHeader.jointCount());
        SkeletonMeshVertexBlock vertexBlock = parseSkeletonMeshVertices(byteReader, header, sectionEnd, meshHeader, joints);
        List<SkeletonMeshMesh> meshes = SkeletonMeshPrimitiveParser.parsePrimitives(
                byteReader, header, sectionEnd, meshHeader.instructionOffset(), vertexBlock.workingVertices(),
                meshHeader.symmetric(), meshHeader.useJointArray(), joints);

        List<SkeletonMeshVertex> parsedVertices = vertexBlock.workingVertices().stream()
                .map(SkeletonMeshWorkingVertex::toModel)
                .toList();
        return new SkeletonMeshResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header), header.getSectionStartPosition(),
                header.getSectionSize(), payloadSize, meshHeader.flags1(), meshHeader.flags2(), meshHeader.flags3(),
                meshHeader.flags4(), meshHeader.flags5(), meshHeader.flags6(), meshHeader.clothEffect(),
                meshHeader.useJointArray(), meshHeader.symmetric(), meshHeader.hasNormals(), meshHeader.occludeType(),
                meshHeader.instructionOffset(), meshHeader.meshCountHint(), meshHeader.instructionCountHint(),
                meshHeader.jointArrayOffset(), meshHeader.jointCount(), meshHeader.vertexCountsOffset(),
                meshHeader.vertexCountsEntryCount(), meshHeader.vertexJointMappingOffset(),
                meshHeader.vertexJointMappingCount(), meshHeader.vertexDataOffset(), meshHeader.vertexDataSizeHint(),
                meshHeader.endOffset(), meshHeader.endOffsetDataSizeHint(), clothProperties, joints,
                vertexBlock.singleJointVertexCount(), vertexBlock.doubleJointVertexCount(), parsedVertices, meshes);
    }

    private static SkeletonMeshHeader readSkeletonMeshHeader(
            ByteReader byteReader, SectionHeader header, int sectionEnd, int dataStart) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x2A, "skeleton mesh header", header.getSectionId());
        int flags1 = byteReader.next8();
        int flags2 = byteReader.next8();
        int flags3 = byteReader.next8();
        boolean clothEffect = (flags3 & 0x01) != 0;
        boolean useJointArray = (flags3 & 0x80) != 0;
        boolean hasNormals = !clothEffect;
        int flags4 = byteReader.next8();
        int flags5 = byteReader.next8();
        boolean symmetric = flags5 == 0x01;
        int flags6 = byteReader.next8();

        int instructionOffset = dataStart + (2 * byteReader.next32());
        int meshCountHint = byteReader.next8();
        int instructionCountHint = byteReader.next8();
        int jointArrayOffset = dataStart + (2 * byteReader.next32());
        int jointCount = byteReader.next16();
        int vertexCountsOffset = dataStart + (2 * byteReader.next32());
        int vertexCountsEntryCount = byteReader.next16();
        int vertexJointMappingOffset = dataStart + (2 * byteReader.next32());
        int vertexJointMappingCount = byteReader.next16();
        int vertexDataOffset = dataStart + (2 * byteReader.next32());
        int vertexDataSizeHint = byteReader.next16();
        int endOffset = dataStart + (2 * byteReader.next32());
        int endOffsetDataSizeHint = byteReader.next16();

        return new SkeletonMeshHeader(
                flags1, flags2, flags3, flags4, flags5, flags6, clothEffect, useJointArray, symmetric, hasNormals,
                flags4, instructionOffset, meshCountHint, instructionCountHint, jointArrayOffset, jointCount,
                vertexCountsOffset, vertexCountsEntryCount, vertexJointMappingOffset, vertexJointMappingCount,
                vertexDataOffset, vertexDataSizeHint, endOffset, endOffsetDataSizeHint);
    }

    private static List<Integer> readSkeletonMeshJoints(
            ByteReader byteReader, SectionHeader header, int sectionEnd, int jointArrayOffset, int jointCount) {
        byteReader.setPosition(jointArrayOffset);
        DatBinaryUtils.requireCountFits(
                byteReader, sectionEnd, jointCount, 2, "skeleton mesh joints", header.getSectionId());
        List<Integer> joints = new ArrayList<>(jointCount);
        for (int i = 0; i < jointCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh joint", header.getSectionId());
            joints.add(byteReader.next16());
        }
        return joints;
    }

    private static SkeletonMeshVertexBlock parseSkeletonMeshVertices(
            ByteReader byteReader, SectionHeader header, int sectionEnd, SkeletonMeshHeader meshHeader, List<Integer> joints) {
        byteReader.setPosition(meshHeader.vertexCountsOffset());
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, meshHeader.vertexCountsEntryCount(), 2,
                "skeleton mesh vertex counts", header.getSectionId());
        if (meshHeader.vertexCountsEntryCount() != 2) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Expected only 2 types of counts");
        }
        int singleJointVertexCount = byteReader.next16();
        int doubleJointVertexCount = byteReader.next16();

        byteReader.setPosition(meshHeader.vertexJointMappingOffset());
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, (long) singleJointVertexCount + doubleJointVertexCount, 4,
                "skeleton mesh vertices", header.getSectionId());
        List<SkeletonMeshWorkingVertex> vertices = new ArrayList<>(singleJointVertexCount + doubleJointVertexCount);
        for (int i = 0; i < singleJointVertexCount + doubleJointVertexCount; i++) {
            vertices.add(new SkeletonMeshWorkingVertex(i));
        }

        byteReader.setPosition(meshHeader.vertexJointMappingOffset());
        parseSkeletonMeshJointRefs(byteReader, sectionEnd, header.getSectionId(), joints, vertices,
                singleJointVertexCount, doubleJointVertexCount, meshHeader.useJointArray());

        byteReader.setPosition(meshHeader.vertexDataOffset());
        parseSkeletonMeshPositionsAndNormals(byteReader, sectionEnd, header.getSectionId(), vertices,
                singleJointVertexCount, doubleJointVertexCount, meshHeader.hasNormals());

        return new SkeletonMeshVertexBlock(singleJointVertexCount, doubleJointVertexCount, vertices);
    }

    private static SkeletonMeshClothProperties parseSkeletonMeshClothData(
            ByteReader byteReader, SectionHeader header, int sectionEnd) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x24, "skeleton mesh cloth header", header.getSectionId());
        int lockedSingleJointVertices = byteReader.next16();
        int lockedDoubleJointVertices = byteReader.next16();
        int clothLinkDataOffset = header.getDataStartPosition() + (2 * byteReader.next32());
        int clothLinkDataSize = byteReader.next16();
        int adjacentLinksSize = byteReader.next16();
        int diagonalLinksSize = byteReader.next16();
        if (adjacentLinksSize + diagonalLinksSize != clothLinkDataSize) {
            throw new IllegalStateException("[" + header.getSectionId()
                    + "] Expected cloth sub-sizes to add up to total size");
        }
        float adjacentSpringFactor = byteReader.nextFloat();
        float diagonalSpringFactor = byteReader.nextFloat();
        float exponentialSpringFactor = byteReader.nextFloat();
        float gravityFactor = byteReader.nextFloat();
        float movementFactor = byteReader.nextFloat();

        byteReader.setPosition(clothLinkDataOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, (adjacentLinksSize + diagonalLinksSize) / 4, 8,
                "skeleton mesh cloth links", header.getSectionId());
        List<SkeletonMeshClothLink> adjacentLinks =
                readClothLinkList(byteReader, sectionEnd, header.getSectionId(), adjacentLinksSize / 4);
        List<SkeletonMeshClothLink> diagonalLinks =
                readClothLinkList(byteReader, sectionEnd, header.getSectionId(), diagonalLinksSize / 4);

        return new SkeletonMeshClothProperties(
                lockedSingleJointVertices, lockedDoubleJointVertices, clothLinkDataOffset, clothLinkDataSize,
                adjacentLinksSize, diagonalLinksSize, adjacentSpringFactor, diagonalSpringFactor,
                exponentialSpringFactor, gravityFactor, movementFactor, adjacentLinks, diagonalLinks);
    }

    private static List<SkeletonMeshClothLink> readClothLinkList(
            ByteReader byteReader, int sectionEnd, String sectionId, int count) {
        List<SkeletonMeshClothLink> links = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "skeleton mesh cloth link", sectionId);
            int index0AndFlag = byteReader.next16();
            int index1AndFlag = byteReader.next16();
            float baseDistance = byteReader.nextFloat();
            links.add(new SkeletonMeshClothLink(
                    new SkeletonMeshClothLinkVertex(index0AndFlag & 0x7FFF, (index0AndFlag & 0x8000) != 0),
                    new SkeletonMeshClothLinkVertex(index1AndFlag & 0x7FFF, (index1AndFlag & 0x8000) != 0),
                    baseDistance));
        }
        return links;
    }

    private static void parseSkeletonMeshJointRefs(
            ByteReader byteReader, int sectionEnd, String sectionId,
            List<Integer> joints, List<SkeletonMeshWorkingVertex> vertices,
            int singleJointedCount, int doubleJointedCount, boolean useJointArray) {
        for (int i = 0; i < singleJointedCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh single-joint refs", sectionId);
            SkeletonMeshWorkingVertex vertex = vertices.get(i);
            vertex.jointRef0 = unpackJointRef(byteReader.next16());
            vertex.jointIndex0 = useJointArray ? jointAt(joints, vertex.jointRef0.index()) : vertex.jointRef0.index();
            vertex.jointRef1 = unpackJointRef(byteReader.next16());
        }
        for (int i = 0; i < doubleJointedCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh double-joint refs", sectionId);
            SkeletonMeshWorkingVertex vertex = vertices.get(singleJointedCount + i);
            vertex.jointRef0 = unpackJointRef(byteReader.next16());
            vertex.jointIndex0 = useJointArray ? jointAt(joints, vertex.jointRef0.index()) : vertex.jointRef0.index();
            vertex.jointRef1 = unpackJointRef(byteReader.next16());
            vertex.jointIndex1 = useJointArray ? jointAt(joints, vertex.jointRef1.index()) : vertex.jointRef1.index();
        }
    }

    private static void parseSkeletonMeshPositionsAndNormals(
            ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices, int singleJointedCount, int doubleJointedCount, boolean hasNormals) {
        for (int i = 0; i < singleJointedCount; i++) {
            SkeletonMeshWorkingVertex vertex = vertices.get(i);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, hasNormals ? 24 : 12,
                    "skeleton mesh single-joint vertex", sectionId);
            vertex.p0 = DatBinaryUtils.readVec3f(byteReader);
            if (hasNormals) {
                vertex.n0 = DatBinaryUtils.readVec3f(byteReader);
            }
        }
        for (int i = 0; i < doubleJointedCount; i++) {
            SkeletonMeshWorkingVertex vertex = vertices.get(singleJointedCount + i);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, hasNormals ? 56 : 32,
                    "skeleton mesh double-joint vertex", sectionId);
            float p0x = byteReader.nextFloat();
            float p1x = byteReader.nextFloat();
            float p0y = byteReader.nextFloat();
            float p1y = byteReader.nextFloat();
            float p0z = byteReader.nextFloat();
            float p1z = byteReader.nextFloat();
            vertex.p0 = new Vec3f(p0x, p0y, p0z);
            vertex.p1 = new Vec3f(p1x, p1y, p1z);
            vertex.joint0Weight = byteReader.nextFloat();
            vertex.joint1Weight = byteReader.nextFloat();
            if (hasNormals) {
                float n0x = byteReader.nextFloat();
                float n1x = byteReader.nextFloat();
                float n0y = byteReader.nextFloat();
                float n1y = byteReader.nextFloat();
                float n0z = byteReader.nextFloat();
                float n1z = byteReader.nextFloat();
                vertex.n0 = new Vec3f(n0x, n0y, n0z);
                vertex.n1 = new Vec3f(n1x, n1y, n1z);
            }
        }
    }

    private static SkeletonMeshJointRef unpackJointRef(int data) {
        return new SkeletonMeshJointRef(data & 0x7F, (data >> 0x7) & 0x7F, (data >> 0xE) & 0x3);
    }

    static int jointAt(List<Integer> joints, int index) {
        if (index < 0 || index >= joints.size()) {
            throw new IllegalStateException("Joint reference " + index + " out of range (" + joints.size() + ")");
        }
        return joints.get(index);
    }

    private record SkeletonMeshHeader(
            int flags1, int flags2, int flags3, int flags4, int flags5, int flags6,
            boolean clothEffect, boolean useJointArray, boolean symmetric, boolean hasNormals, int occludeType,
            int instructionOffset, int meshCountHint, int instructionCountHint,
            int jointArrayOffset, int jointCount,
            int vertexCountsOffset, int vertexCountsEntryCount,
            int vertexJointMappingOffset, int vertexJointMappingCount,
            int vertexDataOffset, int vertexDataSizeHint,
            int endOffset, int endOffsetDataSizeHint
    ) {
    }

    private record SkeletonMeshVertexBlock(
            int singleJointVertexCount,
            int doubleJointVertexCount,
            List<SkeletonMeshWorkingVertex> workingVertices
    ) {
    }

    static final class SkeletonMeshWorkingVertex {
        final int sourceIndex;
        SkeletonMeshJointRef jointRef0;
        Integer jointIndex0;
        SkeletonMeshJointRef jointRef1;
        Integer jointIndex1;
        Vec3f p0 = new Vec3f(0f, 0f, 0f);
        Vec3f p1 = new Vec3f(0f, 0f, 0f);
        Vec3f n0 = new Vec3f(0f, 0f, 0f);
        Vec3f n1 = new Vec3f(0f, 0f, 0f);
        float joint0Weight = 1.0f;
        float joint1Weight = 0.0f;

        SkeletonMeshWorkingVertex(int sourceIndex) {
            this.sourceIndex = sourceIndex;
        }

        SkeletonMeshVertex toModel() {
            return new SkeletonMeshVertex(sourceIndex, jointRef0, jointIndex0, jointRef1, jointIndex1, p0, p1, n0, n1,
                    joint0Weight, joint1Weight);
        }
    }
}

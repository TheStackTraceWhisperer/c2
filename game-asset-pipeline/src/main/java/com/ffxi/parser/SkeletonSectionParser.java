package com.ffxi.parser;

import com.ffxi.io.ByteReader;
import com.ffxi.model.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for skeleton and mesh DAT sections:
 * {@link SectionType#S25_WeightedMesh}, {@link SectionType#S29_Skeleton},
 * {@link SectionType#S2A_SkeletonMesh}, and {@link SectionType#S2B_SkeletonAnimation}.
 */
final class SkeletonSectionParser {

    private SkeletonSectionParser() {
    }

    static WeightedMeshResource parseWeightedMesh(SectionHeader header, ByteReader byteReader,
            boolean zoneResourceDat) {
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        int dataStart = header.getDataStartPosition();

        byteReader.setPosition(dataStart);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x20, "weighted mesh header", header.getSectionId());
        int unknownHeaderValue = byteReader.next16();
        if (unknownHeaderValue != 1) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Expected weighted mesh unk1 == 1, got "
                    + unknownHeaderValue);
        }

        int meshConfig = byteReader.next8();
        boolean alphaDiscard = (meshConfig & 0x80) != 0;
        int weightedSectionCount = meshConfig & 0x0F;
        int offsetExtension = byteReader.next8() * 0x10000;
        int positionCount = byteReader.next16();
        int normalCount = byteReader.next16();
        int indexOffset = byteReader.next16() + offsetExtension + dataStart;
        int primitiveCount = byteReader.next16();
        int vertexCount = primitiveCount * 3;
        int colorOffset = byteReader.next16() + dataStart;
        int uvOffset = byteReader.next16() + offsetExtension + dataStart;
        String textureName = byteReader.nextString(0x10);

        DatBinaryUtils.requireCountFits(byteReader, sectionEnd,
                (long) weightedSectionCount * ((long) positionCount * 12 + (long) normalCount * 4),
                1, "weighted mesh chunks", header.getSectionId());
        List<WeightedMeshChunk> chunks = new ArrayList<>(weightedSectionCount);
        for (int i = 0; i < weightedSectionCount; i++) {
            List<Vec3f> positions = new ArrayList<>(positionCount);
            List<Vec3f> normals = new ArrayList<>(normalCount);
            for (int j = 0; j < positionCount; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 12, "weighted mesh position", header.getSectionId());
                positions.add(DatBinaryUtils.readVec3f(byteReader));
            }
            for (int j = 0; j < normalCount; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "weighted mesh packed normal", header.getSectionId());
                int packedNormals = byteReader.next32();
                float x = ((packedNormals << 0x16) >> 0x16) / 512f;
                float y = ((packedNormals << 0x0C) >> 0x16) / 512f;
                float z = ((packedNormals << 0x02) >> 0x16) / 512f;
                normals.add(new Vec3f(x, y, z));
            }
            chunks.add(new WeightedMeshChunk(positions, normals));
        }

        byteReader.setPosition(colorOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, vertexCount, 4, "weighted mesh colors", header.getSectionId());
        List<BgraColor> colors = new ArrayList<>(vertexCount);
        int colorScaling = zoneResourceDat ? 2 : 1;
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "weighted mesh color", header.getSectionId());
            colors.add(DatBinaryUtils.readBgraColor(byteReader).multiply(colorScaling));
        }

        byteReader.setPosition(uvOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, vertexCount, 8, "weighted mesh uvs", header.getSectionId());
        List<Vec2f> texCoords = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "weighted mesh uv", header.getSectionId());
            texCoords.add(DatBinaryUtils.readVec2f(byteReader));
        }

        byteReader.setPosition(indexOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, (long) vertexCount * 2, 1, "weighted mesh indices", header.getSectionId());
        List<Integer> positionIndices = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "weighted mesh position index", header.getSectionId());
            int positionIndex = byteReader.next16();
            if (positionIndex >= positionCount) {
                throw new IllegalStateException(
                        "[" + header.getSectionId() + "] Position index too large: " + positionIndex);
            }
            positionIndices.add(positionIndex);
        }

        List<Integer> normalIndices = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "weighted mesh normal index", header.getSectionId());
            int normalIndex = byteReader.next16();
            if (normalIndex >= normalCount) {
                throw new IllegalStateException(
                        "[" + header.getSectionId() + "] Normal index too large: " + normalIndex);
            }
            normalIndices.add(normalIndex);
        }

        return new WeightedMeshResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                unknownHeaderValue,
                meshConfig,
                alphaDiscard,
                weightedSectionCount,
                positionCount,
                normalCount,
                primitiveCount,
                indexOffset,
                colorOffset,
                uvOffset,
                textureName,
                offsetExtension,
                zoneResourceDat,
                chunks,
                colors,
                texCoords,
                positionIndices,
                normalIndices
        );
    }

    static SkeletonResource parseSkeleton(SectionHeader header, ByteReader byteReader) {
        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        int dataStart = header.getDataStartPosition();

        DatBinaryUtils.requireCanReadAt((long) dataStart, sectionEnd, 4, "skeleton header", header.getSectionId());
        byteReader.setPosition(dataStart);
        int unknownHeaderValue = byteReader.next16();
        int jointCount = byteReader.next8();

        byteReader.setPosition(dataStart + 4);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, jointCount, 30, "skeleton joints", header.getSectionId());
        List<SkeletonJoint> joints = new ArrayList<>(jointCount);
        for (int i = 0; i < jointCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 30, "skeleton joint", header.getSectionId());
            int maybeParentIndex = byteReader.next8();
            int parentIndex = maybeParentIndex == i ? -1 : maybeParentIndex;
            int padByte = byteReader.next8();
            Quat4f rotation = DatBinaryUtils.readQuat4f(byteReader);
            Vec3f translation = DatBinaryUtils.readVec3f(byteReader);
            joints.add(new SkeletonJoint(parentIndex, padByte, rotation, translation));
        }

        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton references header", header.getSectionId());
        int referenceCount = byteReader.next16();
        int referenceHeaderValue = byteReader.next16();

        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, referenceCount, 26, "skeleton joint references", header.getSectionId());
        List<SkeletonJointReference> jointReferences = new ArrayList<>(referenceCount);
        for (int i = 0; i < referenceCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 26, "skeleton joint reference", header.getSectionId());
            int start = byteReader.getPosition();
            int jointIndex = byteReader.next16();
            Vec3f unknownVector = DatBinaryUtils.readVec3f(byteReader);
            Vec3f positionOffset = DatBinaryUtils.readVec3f(byteReader);
            jointReferences.add(new SkeletonJointReference(jointIndex, unknownVector, positionOffset, start));
        }

        List<SkeletonBoundingBox> boundingBoxes = new ArrayList<>();
        while (DatBinaryUtils.canRead(byteReader, sectionEnd, 4)) {
            Float yMax = nextSkeletonBoundingFloat(byteReader);
            if (yMax == null) {
                break;
            }
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 20, "skeleton bounding box", header.getSectionId());
            Float yMin = nextSkeletonBoundingFloat(byteReader);
            Float xMax = nextSkeletonBoundingFloat(byteReader);
            Float xMin = nextSkeletonBoundingFloat(byteReader);
            Float zMax = nextSkeletonBoundingFloat(byteReader);
            Float zMin = nextSkeletonBoundingFloat(byteReader);
            if (yMin == null || xMax == null || xMin == null || zMax == null || zMin == null) {
                break;
            }
            boundingBoxes.add(new SkeletonBoundingBox(yMax, yMin, xMax, xMin, zMax, zMin));
        }

        return new SkeletonResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                unknownHeaderValue,
                jointCount,
                jointCount * 30,
                referenceCount,
                referenceHeaderValue,
                boundingBoxes.size(),
                joints,
                jointReferences,
                boundingBoxes
        );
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
        List<Integer> joints = readSkeletonMeshJoints(byteReader, header, sectionEnd,
                meshHeader.jointArrayOffset(), meshHeader.jointCount());
        SkeletonMeshVertexBlock vertexBlock = parseSkeletonMeshVertices(byteReader, header, sectionEnd, meshHeader, joints);
        List<SkeletonMeshMesh> meshes = parseSkeletonMeshPrimitives(byteReader, header, sectionEnd,
                meshHeader.instructionOffset(), vertexBlock.workingVertices(),
                meshHeader.symmetric(), meshHeader.useJointArray(), joints);

        List<SkeletonMeshVertex> parsedVertices = vertexBlock.workingVertices().stream()
                .map(SkeletonMeshWorkingVertex::toModel)
                .toList();
        return new SkeletonMeshResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                meshHeader.flags1(),
                meshHeader.flags2(),
                meshHeader.flags3(),
                meshHeader.flags4(),
                meshHeader.flags5(),
                meshHeader.flags6(),
                meshHeader.clothEffect(),
                meshHeader.useJointArray(),
                meshHeader.symmetric(),
                meshHeader.hasNormals(),
                meshHeader.occludeType(),
                meshHeader.instructionOffset(),
                meshHeader.meshCountHint(),
                meshHeader.instructionCountHint(),
                meshHeader.jointArrayOffset(),
                meshHeader.jointCount(),
                meshHeader.vertexCountsOffset(),
                meshHeader.vertexCountsEntryCount(),
                meshHeader.vertexJointMappingOffset(),
                meshHeader.vertexJointMappingCount(),
                meshHeader.vertexDataOffset(),
                meshHeader.vertexDataSizeHint(),
                meshHeader.endOffset(),
                meshHeader.endOffsetDataSizeHint(),
                clothProperties,
                joints,
                vertexBlock.singleJointVertexCount(),
                vertexBlock.doubleJointVertexCount(),
                parsedVertices,
                meshes
        );
    }

    private static SkeletonMeshHeader readSkeletonMeshHeader(ByteReader byteReader, SectionHeader header,
            int sectionEnd, int dataStart) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x2A, "skeleton mesh header", header.getSectionId());
        int flags1 = byteReader.next8();
        int flags2 = byteReader.next8();
        int flags3 = byteReader.next8();
        boolean clothEffect = (flags3 & 0x01) != 0;
        boolean useJointArray = (flags3 & 0x80) != 0;
        boolean hasNormals = !clothEffect;
        int flags4 = byteReader.next8();
        int occludeType = flags4;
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
                flags1, flags2, flags3, flags4, flags5, flags6,
                clothEffect, useJointArray, symmetric, hasNormals, occludeType,
                instructionOffset, meshCountHint, instructionCountHint,
                jointArrayOffset, jointCount,
                vertexCountsOffset, vertexCountsEntryCount,
                vertexJointMappingOffset, vertexJointMappingCount,
                vertexDataOffset, vertexDataSizeHint,
                endOffset, endOffsetDataSizeHint
        );
    }

    private static List<Integer> readSkeletonMeshJoints(ByteReader byteReader, SectionHeader header,
            int sectionEnd, int jointArrayOffset, int jointCount) {
        byteReader.setPosition(jointArrayOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, jointCount, 2, "skeleton mesh joints", header.getSectionId());
        List<Integer> joints = new ArrayList<>(jointCount);
        for (int i = 0; i < jointCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh joint", header.getSectionId());
            joints.add(byteReader.next16());
        }
        return joints;
    }

    private static SkeletonMeshVertexBlock parseSkeletonMeshVertices(ByteReader byteReader, SectionHeader header,
            int sectionEnd, SkeletonMeshHeader meshHeader, List<Integer> joints) {
        byteReader.setPosition(meshHeader.vertexCountsOffset());
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, meshHeader.vertexCountsEntryCount(), 2,
                "skeleton mesh vertex counts", header.getSectionId());
        if (meshHeader.vertexCountsEntryCount() != 2) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Expected only 2 types of counts");
        }
        int singleJointVertexCount = byteReader.next16();
        int doubleJointVertexCount = byteReader.next16();

        // 4 bytes of joint refs per vertex are required further down; reject impossible counts up front.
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

    private static List<SkeletonMeshMesh> parseSkeletonMeshPrimitives(ByteReader byteReader, SectionHeader header,
            int sectionEnd, int instructionOffset, List<SkeletonMeshWorkingVertex> vertices,
            boolean symmetric, boolean useJointArray, List<Integer> joints) {
        byteReader.setPosition(instructionOffset);
        String currentTextureName = "";
        SkeletonMeshRenderProperties currentRenderProperties = defaultRenderProperties();
        List<SkeletonMeshMesh> meshes = new ArrayList<>();

        while (true) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh opcode", header.getSectionId());
            int opCode = byteReader.next16();
            if (opCode == 0xFFFF) {
                break;
            } else if (opCode == 0x8010) {
                currentRenderProperties = readSkeletonMeshRenderProperties(byteReader, sectionEnd, header.getSectionId());
            } else if (opCode == 0x8000) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x10, "skeleton mesh texture name", header.getSectionId());
                currentTextureName = byteReader.nextString(0x10);
            } else if (opCode == 0x5453) {
                parseSkeletonMeshTriStrip(byteReader, sectionEnd, header.getSectionId(), vertices, currentTextureName,
                        currentRenderProperties, symmetric, useJointArray, joints, meshes);
            } else if (opCode == 0x0054) {
                parseSkeletonMeshTriMesh(byteReader, sectionEnd, header.getSectionId(), vertices, currentTextureName,
                        currentRenderProperties, symmetric, useJointArray, joints, meshes);
            } else if (opCode == 0x0043) {
                parseSkeletonMeshUntexturedTriMesh(byteReader, sectionEnd, header.getSectionId(), vertices,
                        currentTextureName, currentRenderProperties, symmetric, useJointArray, joints, meshes);
            } else if (opCode == 0x4353) {
                parseSkeletonMeshSingleColorUntexturedTriStrip(byteReader, sectionEnd, header.getSectionId(), vertices,
                        currentTextureName, currentRenderProperties, symmetric, useJointArray, joints, meshes);
            } else {
                throw new IllegalStateException(
                        "[" + header.getSectionId() + "] Unknown op-code ["
                                + Integer.toHexString(opCode) + "] @ " + byteReader);
            }
        }
        return meshes;
    }

    private static SkeletonMeshClothProperties parseSkeletonMeshClothData(ByteReader byteReader, SectionHeader header,
            int sectionEnd) {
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
        List<SkeletonMeshClothLink> adjacentLinks = new ArrayList<>(adjacentLinksSize / 4);
        for (int i = 0; i < adjacentLinksSize / 4; i++) {
            adjacentLinks.add(readSkeletonMeshClothLink(byteReader, sectionEnd, header.getSectionId()));
        }
        List<SkeletonMeshClothLink> diagonalLinks = new ArrayList<>(diagonalLinksSize / 4);
        for (int i = 0; i < diagonalLinksSize / 4; i++) {
            diagonalLinks.add(readSkeletonMeshClothLink(byteReader, sectionEnd, header.getSectionId()));
        }

        return new SkeletonMeshClothProperties(
                lockedSingleJointVertices,
                lockedDoubleJointVertices,
                clothLinkDataOffset,
                clothLinkDataSize,
                adjacentLinksSize,
                diagonalLinksSize,
                adjacentSpringFactor,
                diagonalSpringFactor,
                exponentialSpringFactor,
                gravityFactor,
                movementFactor,
                adjacentLinks,
                diagonalLinks
        );
    }

    private static SkeletonMeshClothLink readSkeletonMeshClothLink(ByteReader byteReader, int sectionEnd,
            String sectionId) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "skeleton mesh cloth link", sectionId);
        int index0AndFlag = byteReader.next16();
        int index1AndFlag = byteReader.next16();
        float baseDistance = byteReader.nextFloat();
        return new SkeletonMeshClothLink(
                new SkeletonMeshClothLinkVertex(index0AndFlag & 0x7FFF, (index0AndFlag & 0x8000) != 0),
                new SkeletonMeshClothLinkVertex(index1AndFlag & 0x7FFF, (index1AndFlag & 0x8000) != 0),
                baseDistance
        );
    }

    private static void parseSkeletonMeshJointRefs(ByteReader byteReader, int sectionEnd, String sectionId,
            List<Integer> joints, List<SkeletonMeshWorkingVertex> vertices, int singleJointedCount,
            int doubleJointedCount, boolean useJointArray) {
        for (int i = 0; i < singleJointedCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh single-joint refs", sectionId);
            SkeletonMeshWorkingVertex vertex = vertices.get(i);
            vertex.jointRef0 = unpackSkeletonMeshJointRef(byteReader.next16());
            vertex.jointIndex0 = useJointArray ? jointAt(joints, vertex.jointRef0.index()) : vertex.jointRef0.index();
            vertex.jointRef1 = unpackSkeletonMeshJointRef(byteReader.next16());
        }
        for (int i = 0; i < doubleJointedCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh double-joint refs", sectionId);
            SkeletonMeshWorkingVertex vertex = vertices.get(singleJointedCount + i);
            vertex.jointRef0 = unpackSkeletonMeshJointRef(byteReader.next16());
            vertex.jointIndex0 = useJointArray ? jointAt(joints, vertex.jointRef0.index()) : vertex.jointRef0.index();
            vertex.jointRef1 = unpackSkeletonMeshJointRef(byteReader.next16());
            vertex.jointIndex1 = useJointArray ? jointAt(joints, vertex.jointRef1.index()) : vertex.jointRef1.index();
        }
    }

    private static void parseSkeletonMeshPositionsAndNormals(ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices, int singleJointedCount, int doubleJointedCount,
            boolean hasNormals) {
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

    private static SkeletonMeshJointRef unpackSkeletonMeshJointRef(int data) {
        return new SkeletonMeshJointRef(data & 0x7F, (data >> 0x7) & 0x7F, (data >> 0xE) & 0x3);
    }

    private static SkeletonMeshRenderProperties defaultRenderProperties() {
        return new SkeletonMeshRenderProperties(new BgraColor(0x80, 0x80, 0x80, 0x80), 0f, 0f, 0, 0, 0, 0, 1f, 0, 0,
                0, 0f, 0, 0f, false);
    }

    private static SkeletonMeshRenderProperties readSkeletonMeshRenderProperties(ByteReader byteReader, int sectionEnd,
            String sectionId) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 0x28, "skeleton mesh render properties", sectionId);
        BgraColor tFactor = DatBinaryUtils.readBgraColor(byteReader);
        float f0 = byteReader.nextFloat();
        float f1 = byteReader.nextFloat();
        int flag0 = byteReader.next8();
        int displayType = byteReader.next8();
        int flag2 = byteReader.next8();
        int flag3 = byteReader.next8();
        float ambientMultiplier = byteReader.nextFloat();
        int unknown0 = byteReader.next32();
        int unknown1 = byteReader.next32();
        int unknown2 = byteReader.next16();
        float f4 = byteReader.nextFloat();
        int unknown3 = byteReader.next16();
        float specularHighlightPower = byteReader.nextFloat();
        boolean specularHighlightEnabled = byteReader.nextFloat() == 1.0f;
        return new SkeletonMeshRenderProperties(tFactor, f0, f1, flag0, displayType, flag2, flag3, ambientMultiplier,
                unknown0, unknown1, unknown2, f4, unknown3, specularHighlightPower, specularHighlightEnabled);
    }

    private static void parseSkeletonMeshTriStrip(ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices, String textureName,
            SkeletonMeshRenderProperties renderProperties, boolean symmetric, boolean useJointArray, List<Integer> joints,
            List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh tri-strip count", sectionId);
        int triangleCount = byteReader.next16();
        if (triangleCount == 0) {
            return;
        }
        int vertexCount = triangleCount + 2;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        // XIM layout for first 3 vertices: [idx0][idx1][idx2][u0][v0][u1][v1][u2][v2]
        int idx0 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        int idx1 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        int idx2 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 24, "skeleton mesh strip initial uvs", sectionId);
        float u0 = byteReader.nextFloat(); float v0 = byteReader.nextFloat();
        float u1 = byteReader.nextFloat(); float v1 = byteReader.nextFloat();
        float u2 = byteReader.nextFloat(); float v2 = byteReader.nextFloat();
        meshVertices.add(new SkeletonMeshFaceVertex(idx0, u0, v0, new BgraColor(0x80, 0x80, 0x80, 0x80)));
        meshVertices.add(new SkeletonMeshFaceVertex(idx1, u1, v1, new BgraColor(0x80, 0x80, 0x80, 0x80)));
        meshVertices.add(new SkeletonMeshFaceVertex(idx2, u2, v2, new BgraColor(0x80, 0x80, 0x80, 0x80)));
        // Subsequent vertices: [idx][u][v] interleaved
        for (int i = 1; i < triangleCount; i++) {
            meshVertices.add(readTexturedSkeletonMeshVertex(byteReader, sectionEnd, sectionId, vertices));
        }
        addSkeletonMeshWithMirror(meshes, 0x5453, "TriStrip", textureName, triangleCount, vertexCount, true, false,
                false, renderProperties, meshVertices, symmetric, vertices, useJointArray, joints);
    }

    private static void parseSkeletonMeshTriMesh(ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices, String textureName,
            SkeletonMeshRenderProperties renderProperties, boolean symmetric, boolean useJointArray, List<Integer> joints,
            List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh tri-mesh count", sectionId);
        int triangleCount = byteReader.next16();
        int vertexCount = triangleCount * 3;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        // XIM layout per triangle: [idx0][idx1][idx2][u0][v0][u1][v1][u2][v2]
        // All 3 indices first, then all 3 UV pairs
        for (int i = 0; i < triangleCount; i++) {
            int idx0 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            int idx1 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            int idx2 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 24, "skeleton mesh tri uvs", sectionId);
            float u0 = byteReader.nextFloat(); float v0 = byteReader.nextFloat();
            float u1 = byteReader.nextFloat(); float v1 = byteReader.nextFloat();
            float u2 = byteReader.nextFloat(); float v2 = byteReader.nextFloat();
            meshVertices.add(new SkeletonMeshFaceVertex(idx0, u0, v0, new BgraColor(0x80, 0x80, 0x80, 0x80)));
            meshVertices.add(new SkeletonMeshFaceVertex(idx1, u1, v1, new BgraColor(0x80, 0x80, 0x80, 0x80)));
            meshVertices.add(new SkeletonMeshFaceVertex(idx2, u2, v2, new BgraColor(0x80, 0x80, 0x80, 0x80)));
        }
        addSkeletonMeshWithMirror(meshes, 0x0054, "TriMesh", textureName, triangleCount, vertexCount, true, false,
                false, renderProperties, meshVertices, symmetric, vertices, useJointArray, joints);
    }

    private static void parseSkeletonMeshUntexturedTriMesh(ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices, String textureName,
            SkeletonMeshRenderProperties renderProperties, boolean symmetric, boolean useJointArray, List<Integer> joints,
            List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh untextured tri-mesh count", sectionId);
        int triangleCount = byteReader.next16();
        int vertexCount = triangleCount * 3;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        for (int i = 0; i < triangleCount; i++) {
            int v0 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            int v1 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            int v2 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh tri color", sectionId);
            BgraColor color = DatBinaryUtils.readBgraColor(byteReader);
            meshVertices.add(new SkeletonMeshFaceVertex(v0, 0f, 0f, color));
            meshVertices.add(new SkeletonMeshFaceVertex(v1, 0f, 0f, color));
            meshVertices.add(new SkeletonMeshFaceVertex(v2, 0f, 0f, color));
        }
        addSkeletonMeshWithMirror(meshes, 0x0043, "TriMesh", textureName, triangleCount, vertexCount, false, true, true,
                renderProperties, meshVertices, symmetric, vertices, useJointArray, joints);
    }

    private static void parseSkeletonMeshSingleColorUntexturedTriStrip(ByteReader byteReader, int sectionEnd,
            String sectionId, List<SkeletonMeshWorkingVertex> vertices, String textureName,
            SkeletonMeshRenderProperties renderProperties, boolean symmetric, boolean useJointArray, List<Integer> joints,
            List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh untextured tri-strip count", sectionId);
        int triangleCount = byteReader.next16();
        if (triangleCount == 0) {
            return;
        }
        int vertexCount = triangleCount + 2;
        int v0 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        int v1 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        int v2 = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh strip color", sectionId);
        BgraColor color = DatBinaryUtils.readBgraColor(byteReader);
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        meshVertices.add(new SkeletonMeshFaceVertex(v0, 0f, 0f, color));
        meshVertices.add(new SkeletonMeshFaceVertex(v1, 0f, 0f, color));
        meshVertices.add(new SkeletonMeshFaceVertex(v2, 0f, 0f, color));
        for (int i = 1; i < triangleCount; i++) {
            int vertexIndex = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
            meshVertices.add(new SkeletonMeshFaceVertex(vertexIndex, 0f, 0f, color));
        }
        addSkeletonMeshWithMirror(meshes, 0x4353, "TriStrip", textureName, triangleCount, vertexCount, false, true,
                true, renderProperties, meshVertices, symmetric, vertices, useJointArray, joints);
    }

    private static SkeletonMeshFaceVertex readTexturedSkeletonMeshVertex(ByteReader byteReader, int sectionEnd,
            String sectionId, List<SkeletonMeshWorkingVertex> vertices) {
        int vertexIndex = readSkeletonMeshVertexIndex(byteReader, sectionEnd, sectionId, vertices);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "skeleton mesh uv", sectionId);
        float u = byteReader.nextFloat();
        float v = byteReader.nextFloat();
        return new SkeletonMeshFaceVertex(vertexIndex, u, v, new BgraColor(0x80, 0x80, 0x80, 0x80));
    }

    private static int readSkeletonMeshVertexIndex(ByteReader byteReader, int sectionEnd, String sectionId,
            List<SkeletonMeshWorkingVertex> vertices) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh vertex index", sectionId);
        int vertexIndex = byteReader.next16();
        if (vertexIndex < 0 || vertexIndex >= vertices.size()) {
            throw new IllegalStateException("[" + sectionId + "] Vertex index out of range: " + vertexIndex);
        }
        return vertexIndex;
    }

    private static void addSkeletonMeshWithMirror(List<SkeletonMeshMesh> meshes, int opcode, String opcodeName,
            String textureName, int triangleCount, int vertexCount, boolean textured, boolean untextured,
            boolean singleColor, SkeletonMeshRenderProperties renderProperties,
            List<SkeletonMeshFaceVertex> meshVertices, boolean symmetric, List<SkeletonMeshWorkingVertex> vertices,
            boolean useJointArray, List<Integer> joints) {
        List<SkeletonMeshVertex> resolvedVertices = resolveSkeletonMeshVertices(meshVertices, vertices);
        meshes.add(new SkeletonMeshMesh(opcode, opcodeName, textureName, triangleCount, vertexCount, textured,
                untextured, singleColor, false, renderProperties, meshVertices, resolvedVertices));
        if (!symmetric) {
            return;
        }

        List<SkeletonMeshWorkingVertex> mirroredVertices = new ArrayList<>(vertices.size());
        for (SkeletonMeshWorkingVertex vertex : vertices) {
            mirroredVertices.add(flipSkeletonMeshVertex(vertex, useJointArray, joints));
        }
        List<SkeletonMeshVertex> mirroredResolvedVertices = resolveSkeletonMeshVertices(meshVertices, mirroredVertices);
        meshes.add(new SkeletonMeshMesh(opcode, opcodeName, textureName, triangleCount, vertexCount, textured,
                untextured, singleColor, true, renderProperties, meshVertices, mirroredResolvedVertices));
    }

    private static List<SkeletonMeshVertex> resolveSkeletonMeshVertices(List<SkeletonMeshFaceVertex> meshVertices,
            List<SkeletonMeshWorkingVertex> vertices) {
        List<SkeletonMeshVertex> resolvedVertices = new ArrayList<>(meshVertices.size());
        for (SkeletonMeshFaceVertex faceVertex : meshVertices) {
            resolvedVertices.add(vertices.get(faceVertex.vertexIndex()).toModel());
        }
        return resolvedVertices;
    }

    private static SkeletonMeshWorkingVertex flipSkeletonMeshVertex(SkeletonMeshWorkingVertex original,
            boolean useJointArray, List<Integer> joints) {
        SkeletonMeshWorkingVertex mirrored = new SkeletonMeshWorkingVertex(original.sourceIndex);
        mirrored.p0 = flipSkeletonMeshVector(original.p0, original.jointRef0);
        mirrored.p1 = flipSkeletonMeshVector(original.p1, original.jointRef1);
        mirrored.n0 = flipSkeletonMeshVector(original.n0, original.jointRef0);
        mirrored.n1 = flipSkeletonMeshVector(original.n1, original.jointRef1);
        mirrored.jointIndex0 = original.jointRef0 == null ? null
                : (useJointArray ? jointAt(joints, original.jointRef0.flippedIndex()) : original.jointRef0.flippedIndex());
        mirrored.jointIndex1 = original.jointRef1 == null ? null
                : (useJointArray ? jointAt(joints, original.jointRef1.flippedIndex()) : original.jointRef1.flippedIndex());
        mirrored.joint0Weight = original.joint0Weight;
        mirrored.joint1Weight = original.joint1Weight;
        mirrored.jointRef0 = original.jointRef0;
        mirrored.jointRef1 = original.jointRef1;
        return mirrored;
    }

    private static Vec3f flipSkeletonMeshVector(Vec3f original, SkeletonMeshJointRef flipType) {
        if (original == null) {
            return null;
        }
        if (flipType == null) {
            return original;
        }
        return switch (flipType.flipAxis()) {
            case 1 -> new Vec3f(-original.x(), original.y(), original.z());
            case 2 -> new Vec3f(original.x(), -original.y(), original.z());
            case 3 -> new Vec3f(original.x(), original.y(), -original.z());
            default -> original;
        };
    }

    static SkeletonAnimationResource parseSkeletonAnimation(SectionHeader header, ByteReader byteReader) {
        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        int dataStart = header.getDataStartPosition();
        byteReader.setPosition(dataStart);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 10, "skeleton animation header", header.getSectionId());

        int unknownHeaderValue = byteReader.next16();
        int jointCount = byteReader.next16();
        int frameCount = byteReader.next16();
        float keyFrameDuration = byteReader.nextFloat();
        int keyFrameTableOffset = byteReader.getPosition();
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, jointCount, 84,
                "skeleton animation joints", header.getSectionId());
        List<JointAnimation> jointAnimations = new ArrayList<>(jointCount);

        for (int i = 0; i < jointCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 84, "skeleton animation joint", header.getSectionId());
            int jointIndex = byteReader.next32();
            int[] rotationOffsets = byteReader.next32(4);
            float[] rotationConsts = byteReader.nextFloat(4);
            int[] translationOffsets = byteReader.next32(3);
            float[] translationConsts = byteReader.nextFloat(3);
            int[] scaleOffsets = byteReader.next32(3);
            float[] scaleConsts = byteReader.nextFloat(3);

            if (hasNegativeOffset(rotationOffsets) || hasNegativeOffset(translationOffsets) || hasNegativeOffset(scaleOffsets)) {
                continue;
            }

            float[][] rotationFrames = readAnimationSequences(rotationOffsets, rotationConsts, frameCount, byteReader,
                    keyFrameTableOffset, sectionEnd, header.getSectionId(), true);
            float[][] translationFrames = readAnimationSequences(translationOffsets, translationConsts, frameCount, byteReader,
                    keyFrameTableOffset, sectionEnd, header.getSectionId(), false);
            float[][] scaleFrames = readAnimationSequences(scaleOffsets, scaleConsts, frameCount, byteReader,
                    keyFrameTableOffset, sectionEnd, header.getSectionId(), false);

            List<AnimationKeyFrame> frames = new ArrayList<>(frameCount);
            for (int frame = 0; frame < frameCount; frame++) {
                frames.add(new AnimationKeyFrame(
                        rotationFrames[0][frame], rotationFrames[1][frame], rotationFrames[2][frame], rotationFrames[3][frame],
                        translationFrames[0][frame], translationFrames[1][frame], translationFrames[2][frame],
                        scaleFrames[0][frame], scaleFrames[1][frame], scaleFrames[2][frame]
                ));
            }
            jointAnimations.add(new JointAnimation(jointIndex, frames));
        }

        return new SkeletonAnimationResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                unknownHeaderValue,
                jointCount,
                frameCount,
                keyFrameDuration,
                keyFrameTableOffset,
                jointAnimations
        );
    }

    private static boolean hasNegativeOffset(int[] offsets) {
        for (int offset : offsets) {
            if (offset < 0) {
                return true;
            }
        }
        return false;
    }

    private static float[][] readAnimationSequences(int[] offsets, float[] constValues, int frameCount, ByteReader byteReader,
            int keyFrameDataOffset, int sectionEnd, String sectionId, boolean wrapConstants) {
        float[][] sequences = new float[offsets.length][frameCount];
        for (int i = 0; i < offsets.length; i++) {
            if (offsets[i] == 0) {
                float constantValue = wrapConstants ? constValues[i] % 10_000.0f : constValues[i];
                for (int frame = 0; frame < frameCount; frame++) {
                    sequences[i][frame] = constantValue;
                }
            } else {
                sequences[i] = readAnimationSequence(offsets[i], frameCount, byteReader, keyFrameDataOffset, sectionEnd, sectionId);
            }
        }
        return sequences;
    }

    private static float[] readAnimationSequence(int offset, int frameCount, ByteReader byteReader, int keyFrameDataOffset,
            int sectionEnd, String sectionId) {
        long sequencePositionLong = keyFrameDataOffset + offset * 4L;
        DatBinaryUtils.requireCanReadAt(sequencePositionLong, sectionEnd, frameCount * 4L,
                "skeleton animation keyframe sequence", sectionId);
        int sequencePosition = (int) sequencePositionLong;
        int originalPosition = byteReader.getPosition();
        byteReader.setPosition(sequencePosition);
        float[] frames = byteReader.nextFloat(frameCount);
        byteReader.setPosition(originalPosition);
        return frames;
    }

    private static int jointAt(List<Integer> joints, int index) {
        if (index < 0 || index >= joints.size()) {
            throw new IllegalStateException("Joint reference " + index + " out of range (" + joints.size() + ")");
        }
        return joints.get(index);
    }

    private static Float nextSkeletonBoundingFloat(ByteReader byteReader) {
        float value = byteReader.nextFloat();
        return Float.floatToRawIntBits(value) == 0xCDCDCDCD ? null : value;
    }

    private record SkeletonMeshHeader(
            int flags1,
            int flags2,
            int flags3,
            int flags4,
            int flags5,
            int flags6,
            boolean clothEffect,
            boolean useJointArray,
            boolean symmetric,
            boolean hasNormals,
            int occludeType,
            int instructionOffset,
            int meshCountHint,
            int instructionCountHint,
            int jointArrayOffset,
            int jointCount,
            int vertexCountsOffset,
            int vertexCountsEntryCount,
            int vertexJointMappingOffset,
            int vertexJointMappingCount,
            int vertexDataOffset,
            int vertexDataSizeHint,
            int endOffset,
            int endOffsetDataSizeHint
    ) {
    }

    private record SkeletonMeshVertexBlock(
            int singleJointVertexCount,
            int doubleJointVertexCount,
            List<SkeletonMeshWorkingVertex> workingVertices
    ) {
    }

    private static final class SkeletonMeshWorkingVertex {
        private final int sourceIndex;
        private SkeletonMeshJointRef jointRef0;
        private Integer jointIndex0;
        private SkeletonMeshJointRef jointRef1;
        private Integer jointIndex1;
        private Vec3f p0 = new Vec3f(0f, 0f, 0f);
        private Vec3f p1 = new Vec3f(0f, 0f, 0f);
        private Vec3f n0 = new Vec3f(0f, 0f, 0f);
        private Vec3f n1 = new Vec3f(0f, 0f, 0f);
        private float joint0Weight = 1.0f;
        private float joint1Weight = 0.0f;

        private SkeletonMeshWorkingVertex(int sourceIndex) {
            this.sourceIndex = sourceIndex;
        }

        private SkeletonMeshVertex toModel() {
            return new SkeletonMeshVertex(sourceIndex, jointRef0, jointIndex0, jointRef1, jointIndex1, p0, p1, n0, n1,
                    joint0Weight, joint1Weight);
        }
    }
}

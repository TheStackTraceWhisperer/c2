package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.BgraColor;
import catalyst.dat.model.Quat4f;
import catalyst.dat.model.SkeletonBoundingBox;
import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.SkeletonJointReference;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.Vec2f;
import catalyst.dat.model.Vec3f;
import catalyst.dat.model.WeightedMeshChunk;
import catalyst.dat.model.WeightedMeshResource;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for {@link SectionType#S25_WeightedMesh} and {@link SectionType#S29_Skeleton}.
 */
final class WeightedMeshSectionParser {

    private WeightedMeshSectionParser() {
    }

    static WeightedMeshResource parseWeightedMesh(
            SectionHeader header, ByteReader byteReader, boolean zoneResourceDat) {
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

        List<WeightedMeshChunk> chunks = readWeightedChunks(
                byteReader, sectionEnd, header.getSectionId(), weightedSectionCount, positionCount, normalCount);
        List<BgraColor> colors = readVertexColors(
                byteReader, colorOffset, sectionEnd, header.getSectionId(), vertexCount, zoneResourceDat);
        List<Vec2f> texCoords = readTexCoords(
                byteReader, uvOffset, sectionEnd, header.getSectionId(), vertexCount);

        byteReader.setPosition(indexOffset);
        DatBinaryUtils.requireCountFits(
                byteReader, sectionEnd, (long) vertexCount * 2, 1, "weighted mesh indices", header.getSectionId());
        List<Integer> positionIndices = readValidatedIndices(
                byteReader, sectionEnd, header.getSectionId(), vertexCount, positionCount, "Position");
        List<Integer> normalIndices = readValidatedIndices(
                byteReader, sectionEnd, header.getSectionId(), vertexCount, normalCount, "Normal");

        return new WeightedMeshResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header), header.getSectionStartPosition(),
                header.getSectionSize(), payloadSize, unknownHeaderValue, meshConfig, alphaDiscard,
                weightedSectionCount, positionCount, normalCount, primitiveCount, indexOffset, colorOffset, uvOffset,
                textureName, offsetExtension, zoneResourceDat, chunks, colors, texCoords, positionIndices, normalIndices);
    }

    private static List<WeightedMeshChunk> readWeightedChunks(
            ByteReader byteReader, int sectionEnd, String sectionId,
            int weightedSectionCount, int positionCount, int normalCount) {
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd,
                (long) weightedSectionCount * ((long) positionCount * 12 + (long) normalCount * 4),
                1, "weighted mesh chunks", sectionId);
        List<WeightedMeshChunk> chunks = new ArrayList<>(weightedSectionCount);
        for (int i = 0; i < weightedSectionCount; i++) {
            List<Vec3f> positions = new ArrayList<>(positionCount);
            List<Vec3f> normals = new ArrayList<>(normalCount);
            for (int j = 0; j < positionCount; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 12, "weighted mesh position", sectionId);
                positions.add(DatBinaryUtils.readVec3f(byteReader));
            }
            for (int j = 0; j < normalCount; j++) {
                DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "weighted mesh packed normal", sectionId);
                int packed = byteReader.next32();
                normals.add(new Vec3f(
                        ((packed << 0x16) >> 0x16) / 512f,
                        ((packed << 0x0C) >> 0x16) / 512f,
                        ((packed << 0x02) >> 0x16) / 512f));
            }
            chunks.add(new WeightedMeshChunk(positions, normals));
        }
        return chunks;
    }

    private static List<BgraColor> readVertexColors(
            ByteReader byteReader, int colorOffset, int sectionEnd, String sectionId,
            int vertexCount, boolean zoneResourceDat) {
        byteReader.setPosition(colorOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, vertexCount, 4, "weighted mesh colors", sectionId);
        List<BgraColor> colors = new ArrayList<>(vertexCount);
        int scaling = zoneResourceDat ? 2 : 1;
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "weighted mesh color", sectionId);
            colors.add(DatBinaryUtils.readBgraColor(byteReader).multiply(scaling));
        }
        return colors;
    }

    private static List<Vec2f> readTexCoords(
            ByteReader byteReader, int uvOffset, int sectionEnd, String sectionId, int vertexCount) {
        byteReader.setPosition(uvOffset);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, vertexCount, 8, "weighted mesh uvs", sectionId);
        List<Vec2f> texCoords = new ArrayList<>(vertexCount);
        for (int i = 0; i < vertexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "weighted mesh uv", sectionId);
            texCoords.add(DatBinaryUtils.readVec2f(byteReader));
        }
        return texCoords;
    }

    private static List<Integer> readValidatedIndices(
            ByteReader byteReader, int sectionEnd, String sectionId, int count, int maxBound, String kind) {
        List<Integer> indices = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "weighted mesh index", sectionId);
            int value = byteReader.next16();
            if (value >= maxBound) {
                throw new IllegalStateException("[" + sectionId + "] " + kind + " index too large: " + value);
            }
            indices.add(value);
        }
        return indices;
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
        List<SkeletonJoint> joints = readSkeletonJoints(byteReader, sectionEnd, header.getSectionId(), jointCount);

        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton references header", header.getSectionId());
        int referenceCount = byteReader.next16();
        int referenceHeaderValue = byteReader.next16();

        List<SkeletonJointReference> jointReferences =
                readJointReferences(byteReader, sectionEnd, header.getSectionId(), referenceCount);
        List<SkeletonBoundingBox> boundingBoxes =
                readBoundingBoxes(byteReader, sectionEnd, header.getSectionId());

        return new SkeletonResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header), header.getSectionStartPosition(),
                header.getSectionSize(), payloadSize, unknownHeaderValue, jointCount, jointCount * 30,
                referenceCount, referenceHeaderValue, boundingBoxes.size(), joints, jointReferences, boundingBoxes);
    }

    private static List<SkeletonJoint> readSkeletonJoints(
            ByteReader byteReader, int sectionEnd, String sectionId, int jointCount) {
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, jointCount, 30, "skeleton joints", sectionId);
        List<SkeletonJoint> joints = new ArrayList<>(jointCount);
        for (int i = 0; i < jointCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 30, "skeleton joint", sectionId);
            int maybeParentIndex = byteReader.next8();
            int parentIndex = maybeParentIndex == i ? -1 : maybeParentIndex;
            int padByte = byteReader.next8();
            Quat4f rotation = DatBinaryUtils.readQuat4f(byteReader);
            Vec3f translation = DatBinaryUtils.readVec3f(byteReader);
            joints.add(new SkeletonJoint(parentIndex, padByte, rotation, translation));
        }
        return joints;
    }

    private static List<SkeletonJointReference> readJointReferences(
            ByteReader byteReader, int sectionEnd, String sectionId, int referenceCount) {
        DatBinaryUtils.requireCountFits(
                byteReader, sectionEnd, referenceCount, 26, "skeleton joint references", sectionId);
        List<SkeletonJointReference> jointReferences = new ArrayList<>(referenceCount);
        for (int i = 0; i < referenceCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 26, "skeleton joint reference", sectionId);
            int start = byteReader.getPosition();
            int jointIndex = byteReader.next16();
            Vec3f unknownVector = DatBinaryUtils.readVec3f(byteReader);
            Vec3f positionOffset = DatBinaryUtils.readVec3f(byteReader);
            jointReferences.add(new SkeletonJointReference(jointIndex, unknownVector, positionOffset, start));
        }
        return jointReferences;
    }

    private static List<SkeletonBoundingBox> readBoundingBoxes(
            ByteReader byteReader, int sectionEnd, String sectionId) {
        List<SkeletonBoundingBox> boundingBoxes = new ArrayList<>();
        while (DatBinaryUtils.canRead(byteReader, sectionEnd, 4)) {
            Float yMax = nextSkeletonBoundingFloat(byteReader);
            if (yMax == null) {
                break;
            }
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 20, "skeleton bounding box", sectionId);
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
        return boundingBoxes;
    }

    private static Float nextSkeletonBoundingFloat(ByteReader byteReader) {
        float value = byteReader.nextFloat();
        return Float.floatToRawIntBits(value) == 0xCDCDCDCD ? null : value;
    }
}

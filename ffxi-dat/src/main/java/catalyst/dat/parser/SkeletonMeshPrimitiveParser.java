package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.BgraColor;
import catalyst.dat.model.SkeletonMeshFaceVertex;
import catalyst.dat.model.SkeletonMeshJointRef;
import catalyst.dat.model.SkeletonMeshMesh;
import catalyst.dat.model.SkeletonMeshRenderProperties;
import catalyst.dat.model.SkeletonMeshVertex;
import catalyst.dat.model.Vec3f;
import catalyst.dat.parser.SkeletonMeshSectionParser.SkeletonMeshWorkingVertex;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private primitive instruction decoder for {@link SectionType#S2A_SkeletonMesh}.
 */
final class SkeletonMeshPrimitiveParser {

    private static final BgraColor WHITE_COLOR = new BgraColor(0x80, 0x80, 0x80, 0x80);

    private record DrawContext(
            String sectionId,
            List<SkeletonMeshWorkingVertex> vertices,
            String textureName,
            SkeletonMeshRenderProperties renderProperties,
            boolean symmetric,
            boolean useJointArray,
            List<Integer> joints
    ) {
    }

    private SkeletonMeshPrimitiveParser() {
    }

    static List<SkeletonMeshMesh> parsePrimitives(
            ByteReader byteReader, SectionHeader header, int sectionEnd, int instructionOffset,
            List<SkeletonMeshWorkingVertex> vertices, boolean symmetric, boolean useJointArray, List<Integer> joints) {
        byteReader.setPosition(instructionOffset);
        String currentTextureName = "";
        SkeletonMeshRenderProperties currentRenderProperties = defaultRenderProperties();
        List<SkeletonMeshMesh> meshes = new ArrayList<>();

        while (true) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh opcode", header.getSectionId());
            int opCode = byteReader.next16();
            if (opCode == 0xFFFF) {
                break;
            }
            if (opCode == 0x8010) {
                currentRenderProperties = readRenderProperties(byteReader, sectionEnd, header.getSectionId());
            } else if (opCode == 0x8000) {
                DatBinaryUtils.requireCanRead(
                        byteReader, sectionEnd, 0x10, "skeleton mesh texture name", header.getSectionId());
                currentTextureName = byteReader.nextString(0x10);
            } else {
                DrawContext ctx = new DrawContext(
                        header.getSectionId(), vertices, currentTextureName,
                        currentRenderProperties, symmetric, useJointArray, joints);
                dispatchDrawOpcode(opCode, byteReader, sectionEnd, ctx, meshes);
            }
        }
        return meshes;
    }

    private static void dispatchDrawOpcode(
            int opCode, ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshMesh> meshes) {
        switch (opCode) {
            case 0x5453 -> parseTriStrip(byteReader, sectionEnd, ctx, meshes);
            case 0x0054 -> parseTriMesh(byteReader, sectionEnd, ctx, meshes);
            case 0x0043 -> parseUntexturedTriMesh(byteReader, sectionEnd, ctx, meshes);
            case 0x4353 -> parseSingleColorUntexturedTriStrip(byteReader, sectionEnd, ctx, meshes);
            default -> throw new IllegalStateException(
                    "[" + ctx.sectionId() + "] Unknown op-code [" + Integer.toHexString(opCode) + "] @ " + byteReader);
        }
    }

    private static SkeletonMeshRenderProperties defaultRenderProperties() {
        return new SkeletonMeshRenderProperties(
                WHITE_COLOR, 0f, 0f, 0, 0, 0, 0, 1f, 0, 0, 0, 0f, 0, 0f, false);
    }

    private static SkeletonMeshRenderProperties readRenderProperties(
            ByteReader byteReader, int sectionEnd, String sectionId) {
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

    private static void parseTriStrip(
            ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh tri-strip count", ctx.sectionId());
        int triangleCount = byteReader.next16();
        if (triangleCount == 0) {
            return;
        }
        int vertexCount = triangleCount + 2;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        appendTexturedTriangle(byteReader, sectionEnd, ctx, meshVertices);
        for (int i = 1; i < triangleCount; i++) {
            meshVertices.add(readTexturedVertex(byteReader, sectionEnd, ctx));
        }
        addMeshWithMirror(meshes, 0x5453, "TriStrip", triangleCount, vertexCount, true, false, false,
                meshVertices, ctx);
    }

    private static void parseTriMesh(
            ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh tri-mesh count", ctx.sectionId());
        int triangleCount = byteReader.next16();
        int vertexCount = triangleCount * 3;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        for (int i = 0; i < triangleCount; i++) {
            appendTexturedTriangle(byteReader, sectionEnd, ctx, meshVertices);
        }
        addMeshWithMirror(meshes, 0x0054, "TriMesh", triangleCount, vertexCount, true, false, false,
                meshVertices, ctx);
    }

    private static void appendTexturedTriangle(
            ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshFaceVertex> meshVertices) {
        int idx0 = readVertexIndex(byteReader, sectionEnd, ctx);
        int idx1 = readVertexIndex(byteReader, sectionEnd, ctx);
        int idx2 = readVertexIndex(byteReader, sectionEnd, ctx);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 24, "skeleton mesh textured tri uvs", ctx.sectionId());
        float u0 = byteReader.nextFloat();
        float v0 = byteReader.nextFloat();
        float u1 = byteReader.nextFloat();
        float v1 = byteReader.nextFloat();
        float u2 = byteReader.nextFloat();
        float v2 = byteReader.nextFloat();
        meshVertices.add(new SkeletonMeshFaceVertex(idx0, u0, v0, WHITE_COLOR));
        meshVertices.add(new SkeletonMeshFaceVertex(idx1, u1, v1, WHITE_COLOR));
        meshVertices.add(new SkeletonMeshFaceVertex(idx2, u2, v2, WHITE_COLOR));
    }

    private static void parseUntexturedTriMesh(
            ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh untextured tri-mesh count", ctx.sectionId());
        int triangleCount = byteReader.next16();
        int vertexCount = triangleCount * 3;
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        for (int i = 0; i < triangleCount; i++) {
            int v0 = readVertexIndex(byteReader, sectionEnd, ctx);
            int v1 = readVertexIndex(byteReader, sectionEnd, ctx);
            int v2 = readVertexIndex(byteReader, sectionEnd, ctx);
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh tri color", ctx.sectionId());
            BgraColor color = DatBinaryUtils.readBgraColor(byteReader);
            meshVertices.add(new SkeletonMeshFaceVertex(v0, 0f, 0f, color));
            meshVertices.add(new SkeletonMeshFaceVertex(v1, 0f, 0f, color));
            meshVertices.add(new SkeletonMeshFaceVertex(v2, 0f, 0f, color));
        }
        addMeshWithMirror(meshes, 0x0043, "TriMesh", triangleCount, vertexCount, false, true, true,
                meshVertices, ctx);
    }

    private static void parseSingleColorUntexturedTriStrip(
            ByteReader byteReader, int sectionEnd, DrawContext ctx, List<SkeletonMeshMesh> meshes) {
        DatBinaryUtils.requireCanRead(
                byteReader, sectionEnd, 2, "skeleton mesh untextured tri-strip count", ctx.sectionId());
        int triangleCount = byteReader.next16();
        if (triangleCount == 0) {
            return;
        }
        int vertexCount = triangleCount + 2;
        int v0 = readVertexIndex(byteReader, sectionEnd, ctx);
        int v1 = readVertexIndex(byteReader, sectionEnd, ctx);
        int v2 = readVertexIndex(byteReader, sectionEnd, ctx);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "skeleton mesh strip color", ctx.sectionId());
        BgraColor color = DatBinaryUtils.readBgraColor(byteReader);
        List<SkeletonMeshFaceVertex> meshVertices = new ArrayList<>(vertexCount);
        meshVertices.add(new SkeletonMeshFaceVertex(v0, 0f, 0f, color));
        meshVertices.add(new SkeletonMeshFaceVertex(v1, 0f, 0f, color));
        meshVertices.add(new SkeletonMeshFaceVertex(v2, 0f, 0f, color));
        for (int i = 1; i < triangleCount; i++) {
            meshVertices.add(new SkeletonMeshFaceVertex(readVertexIndex(byteReader, sectionEnd, ctx), 0f, 0f, color));
        }
        addMeshWithMirror(meshes, 0x4353, "TriStrip", triangleCount, vertexCount, false, true, true,
                meshVertices, ctx);
    }

    private static SkeletonMeshFaceVertex readTexturedVertex(ByteReader byteReader, int sectionEnd, DrawContext ctx) {
        int vertexIndex = readVertexIndex(byteReader, sectionEnd, ctx);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 8, "skeleton mesh uv", ctx.sectionId());
        return new SkeletonMeshFaceVertex(vertexIndex, byteReader.nextFloat(), byteReader.nextFloat(), WHITE_COLOR);
    }

    private static int readVertexIndex(ByteReader byteReader, int sectionEnd, DrawContext ctx) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 2, "skeleton mesh vertex index", ctx.sectionId());
        int vertexIndex = byteReader.next16();
        if (vertexIndex < 0 || vertexIndex >= ctx.vertices().size()) {
            throw new IllegalStateException("[" + ctx.sectionId() + "] Vertex index out of range: " + vertexIndex);
        }
        return vertexIndex;
    }

    private static void addMeshWithMirror(
            List<SkeletonMeshMesh> meshes, int opcode, String opcodeName, int triangleCount, int vertexCount,
            boolean textured, boolean untextured, boolean singleColor,
            List<SkeletonMeshFaceVertex> meshVertices, DrawContext ctx) {
        List<SkeletonMeshVertex> resolved = resolveVertices(meshVertices, ctx.vertices());
        meshes.add(new SkeletonMeshMesh(opcode, opcodeName, ctx.textureName(), triangleCount, vertexCount,
                textured, untextured, singleColor, false, ctx.renderProperties(), meshVertices, resolved));
        if (!ctx.symmetric()) {
            return;
        }
        List<SkeletonMeshWorkingVertex> mirroredWorking = new ArrayList<>(ctx.vertices().size());
        for (SkeletonMeshWorkingVertex vertex : ctx.vertices()) {
            mirroredWorking.add(flipWorkingVertex(vertex, ctx.useJointArray(), ctx.joints()));
        }
        List<SkeletonMeshVertex> mirroredResolved = resolveVertices(meshVertices, mirroredWorking);
        meshes.add(new SkeletonMeshMesh(opcode, opcodeName, ctx.textureName(), triangleCount, vertexCount,
                textured, untextured, singleColor, true, ctx.renderProperties(), meshVertices, mirroredResolved));
    }

    private static List<SkeletonMeshVertex> resolveVertices(
            List<SkeletonMeshFaceVertex> meshVertices, List<SkeletonMeshWorkingVertex> vertices) {
        List<SkeletonMeshVertex> resolved = new ArrayList<>(meshVertices.size());
        for (SkeletonMeshFaceVertex faceVertex : meshVertices) {
            resolved.add(vertices.get(faceVertex.vertexIndex()).toModel());
        }
        return resolved;
    }

    private static SkeletonMeshWorkingVertex flipWorkingVertex(
            SkeletonMeshWorkingVertex original, boolean useJointArray, List<Integer> joints) {
        SkeletonMeshWorkingVertex mirrored = new SkeletonMeshWorkingVertex(original.sourceIndex);
        mirrored.p0 = flipVector(original.p0, original.jointRef0);
        mirrored.p1 = flipVector(original.p1, original.jointRef1);
        mirrored.n0 = flipVector(original.n0, original.jointRef0);
        mirrored.n1 = flipVector(original.n1, original.jointRef1);
        mirrored.jointIndex0 = flippedJointIndex(original.jointRef0, useJointArray, joints);
        mirrored.jointIndex1 = flippedJointIndex(original.jointRef1, useJointArray, joints);
        mirrored.joint0Weight = original.joint0Weight;
        mirrored.joint1Weight = original.joint1Weight;
        mirrored.jointRef0 = original.jointRef0;
        mirrored.jointRef1 = original.jointRef1;
        return mirrored;
    }

    private static Integer flippedJointIndex(
            SkeletonMeshJointRef ref, boolean useJointArray, List<Integer> joints) {
        if (ref == null) {
            return null;
        }
        return useJointArray ? SkeletonMeshSectionParser.jointAt(joints, ref.flippedIndex()) : ref.flippedIndex();
    }

    private static Vec3f flipVector(Vec3f original, SkeletonMeshJointRef flipType) {
        if (original == null || flipType == null) {
            return original;
        }
        return switch (flipType.flipAxis()) {
            case 1 -> new Vec3f(-original.x(), original.y(), original.z());
            case 2 -> new Vec3f(original.x(), -original.y(), original.z());
            case 3 -> new Vec3f(original.x(), original.y(), -original.z());
            default -> original;
        };
    }
}

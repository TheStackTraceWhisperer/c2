package catalyst.dat.parser;

import catalyst.dat.io.ByteReader;
import catalyst.dat.model.RawCollisionMesh;
import catalyst.dat.model.RawCollisionTransform;
import catalyst.dat.model.RawCollisionTriangle;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private binary parser for raw collision transforms and collision triangle meshes
 * inside {@code S1C_ZoneDef} sections.
 */
final class ZoneCollisionMeshParser {

    private ZoneCollisionMeshParser() {
    }

    static RawCollisionTransform parseTransform(ByteReader reader, int offset) {
        float[] toWorldSpace = readFloatMatrix4(reader);
        float[] toCollisionSpace = readFloatMatrix4(reader);

        // Skip translation, rotation, scale bounding vectors (9 floats)
        reader.setPosition(reader.getPosition() + 36);

        int miscFlags = reader.next32();
        reader.next32(); // cullingGroupOffset
        int lightIndicesPacked = reader.next32();

        String environmentId = decodeFourCc(reader.next32());
        float yMin = reader.nextFloat();
        float yMax = reader.nextFloat();

        int rawSubAreaLinkId = reader.next32();
        Integer subAreaLinkId = (rawSubAreaLinkId != 0) ? rawSubAreaLinkId : null;

        int mapId = 0x8 * ((miscFlags >>> 26) & 0x3) + ((miscFlags >>> 3) & 0x7);

        return new RawCollisionTransform(offset, toWorldSpace, toCollisionSpace, mapId, miscFlags,
                subAreaLinkId, lightIndicesPacked, environmentId, yMin, yMax);
    }

    static RawCollisionMesh parseCollisionMesh(ByteReader reader, int offset, int dataStartPosition) {
        int positionOffset = reader.next32() + dataStartPosition;
        int directionOffset = reader.next32() + dataStartPosition;
        int indexOffset = reader.next32() + dataStartPosition;

        int numTris = reader.next16();
        reader.next16(); // unk

        if (indexOffset < 0 || (long) indexOffset + numTris * 8L > reader.getBytes().length) {
            throw new IllegalStateException("Collision mesh indices out of range at 0x" + Integer.toHexString(indexOffset));
        }

        List<RawCollisionTriangle> triangles = new ArrayList<>(numTris);
        reader.setPosition(indexOffset);
        for (int i = 0; i < numTris; i++) {
            triangles.add(parseMeshTriangle(reader, positionOffset, directionOffset));
        }

        // Sort triangles by descending abs(ny) to ease collision resolution with stairs (matching xim)
        triangles.sort((a, b) -> Float.compare(Math.abs(b.ny()), Math.abs(a.ny())));

        return new RawCollisionMesh(offset, triangles);
    }

    private static float[] readFloatMatrix4(ByteReader reader) {
        float[] matrix = new float[16];
        for (int i = 0; i < 16; i++) {
            matrix[i] = reader.nextFloat();
        }
        return matrix;
    }

    private static String decodeFourCc(int raw) {
        if (raw == 0) {
            return "";
        }
        char[] chars = new char[4];
        int len = 0;
        for (int i = 0; i < 4; i++) {
            int b = (raw >>> (8 * i)) & 0xFF;
            if (b == 0) {
                break;
            }
            chars[len++] = (char) b;
        }
        return len == 0 ? "" : new String(chars, 0, len).trim();
    }

    private static RawCollisionTriangle parseMeshTriangle(
            ByteReader reader, int positionOffset, int directionOffset) {
        int rawP0 = reader.next16();
        int pOff0 = positionOffset + (rawP0 & 0x7FFF) * 12;
        int rawP1 = reader.next16();
        int pOff1 = positionOffset + (rawP1 & 0x3FFF) * 12;
        int rawP2 = reader.next16();
        int pOff2 = positionOffset + (rawP2 & 0x3FFF) * 12;
        int rawD = reader.next16();
        int dOff = directionOffset + (rawD & 0x7FFF) * 12;

        requireVec3Readable(reader, pOff0, "p0");
        requireVec3Readable(reader, pOff1, "p1");
        requireVec3Readable(reader, pOff2, "p2");
        requireVec3Readable(reader, dOff, "normal");

        int nextIndexPos = reader.getPosition();
        reader.setPosition(pOff0);
        float v0x = reader.nextFloat(), v0y = reader.nextFloat(), v0z = reader.nextFloat();
        reader.setPosition(pOff1);
        float v1x = reader.nextFloat(), v1y = reader.nextFloat(), v1z = reader.nextFloat();
        reader.setPosition(pOff2);
        float v2x = reader.nextFloat(), v2y = reader.nextFloat(), v2z = reader.nextFloat();
        reader.setPosition(dOff);
        float nx = reader.nextFloat(), ny = reader.nextFloat(), nz = reader.nextFloat();
        reader.setPosition(nextIndexPos);

        int f0 = rawP0 >>> 12;
        int f1 = rawP1 >>> 12;
        int f2 = rawP2 >>> 12;
        int f3 = rawD >>> 12;
        int triFlags = (f0 << 12) | (f1 << 8) | (f2 << 4) | f3;
        int terrainIndex = ((f0 & 0x8) >>> 3) + ((f1 & 0x8) >>> 2) + ((f2 & 0x8) >>> 1) + (f3 & 0x8);

        return new RawCollisionTriangle(
                v0x, v0y, v0z, v1x, v1y, v1z, v2x, v2y, v2z, nx, ny, nz, triFlags, terrainIndex);
    }

    private static void requireVec3Readable(ByteReader reader, int offset, String label) {
        if (offset < 0 || (long) offset + 12L > reader.getBytes().length) {
            throw new IllegalStateException("Collision mesh " + label + " out of range at 0x" + Integer.toHexString(offset));
        }
    }
}

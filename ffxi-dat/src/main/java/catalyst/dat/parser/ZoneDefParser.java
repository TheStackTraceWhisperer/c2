package catalyst.dat.parser;

import catalyst.dat.crypto.ZoneDecryptor;
import catalyst.dat.io.ByteReader;
import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.model.RawCollisionMesh;
import catalyst.dat.model.RawCollisionObject;
import catalyst.dat.model.RawCollisionObjectGroup;
import catalyst.dat.model.RawCollisionTransform;
import catalyst.dat.model.ZoneCollisionData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Parses {@code S1C_ZoneDef} sections from FFXI zone DAT files, extracting 3D collision meshes,
 * transform instances, and the 2D spatial collision grid.
 */
public final class ZoneDefParser {

    /** Upper bound on zone collision grid cells accepted from untrusted data. */
    private static final long MAX_COLLISION_GRID_CELLS = 1L << 22;

    private ZoneDefParser() {
    }

    /**
     * Scans the DAT buffer for the {@code S1C_ZoneDef} section and parses its collision geometry.
     */
    public static Optional<ZoneCollisionData> parseFromDat(ByteReader reader) {
        if (reader == null) {
            return Optional.empty();
        }
        reader.setPosition(0);
        List<SectionHeader> sections = DatSectionScanner.scanSections(reader);
        for (SectionHeader header : sections) {
            if (header.getSectionType() == SectionType.S1C_ZoneDef) {
                return Optional.ofNullable(parse(reader, header));
            }
        }
        return Optional.empty();
    }

    /**
     * Parses collision geometry from a specific {@code S1C_ZoneDef} section header.
     */
    public static ZoneCollisionData parse(ByteReader reader, SectionHeader header) {
        if (header.getSectionType() != SectionType.S1C_ZoneDef) {
            throw new IllegalArgumentException("Expected S1C_ZoneDef, but got " + header.getSectionType());
        }

        ZoneDecryptor.decryptZoneObjects(header, reader);

        reader.setPosition(header.getDataStartPosition());

        reader.next32(); // decryptInfo
        reader.next32(); // keyNodeData

        int collisionMeshOffset = reader.next32();
        if (collisionMeshOffset <= 0) {
            return null; // Zones without collision mesh (e.g. ship hulls)
        }

        int zoneBlocksX = reader.next8();
        int zoneBlocksZ = reader.next8();

        int blockWidth = reader.next8();
        int blockLength = reader.next8();

        reader.next32(); // spacePartitioningTreeOffset
        reader.next32(); // cullingTablesOffset
        reader.next32(); // pointLightOffset
        reader.next32(); // unknown

        return parseCollisionMeshSection(
                reader,
                header.getDataStartPosition(),
                header.getNextSectionOffset(),
                collisionMeshOffset,
                zoneBlocksX,
                zoneBlocksZ,
                blockWidth,
                blockLength
        );
    }

    /**
     * Parses the collision mesh section from an already-decrypted {@code S1C_ZoneDef} buffer.
     * Callers must ensure {@link ZoneDecryptor#decryptZoneObjects} (or equivalent)
     * has already been applied once before invoking this method.
     */
    public static ZoneCollisionData parseCollisionMeshSection(
            ByteReader reader,
            int dataStartPosition,
            int sectionEndPosition,
            int collisionMeshOffset,
            int zoneBlocksX,
            int zoneBlocksZ,
            int blockWidth,
            int blockLength
    ) {
        if (collisionMeshOffset <= 0 || reader == null) {
            return null;
        }

        int effectiveSectionEnd = Math.min(sectionEndPosition, reader.getBytes().length);
        long absCollOffsetLong = (long) dataStartPosition + collisionMeshOffset;
        if (absCollOffsetLong < dataStartPosition || absCollOffsetLong + 32L > effectiveSectionEnd) {
            throw new IllegalStateException("Collision mesh header out of range at 0x" + Long.toHexString(absCollOffsetLong));
        }

        reader.setPosition((int) absCollOffsetLong);

        reader.next32(); // numMeshes
        reader.next32(); // firstMeshOffset

        int matrixMeshPairCount = reader.next32();
        int matrixMeshPairsOffset = reader.next32() + dataStartPosition;

        int collisionMapOffset = reader.next32() + dataStartPosition;
        reader.next32(); // collisionMeshTransformsOffset

        reader.next32(); // space tree index count match
        reader.next32(); // 0

        if (matrixMeshPairCount < 0
                || matrixMeshPairsOffset < dataStartPosition
                || (long) matrixMeshPairsOffset + (long) matrixMeshPairCount * 8L > effectiveSectionEnd) {
            throw new IllegalStateException("Collision groups table out of range: count=" + matrixMeshPairCount
                    + " offset=0x" + Integer.toHexString(matrixMeshPairsOffset));
        }

        List<RawCollisionObjectGroup> collisionGroups = new ArrayList<>(matrixMeshPairCount);
        Map<Integer, Integer> collisionGroupsByIndex = new HashMap<>();
        parseCollisionGroups(reader, dataStartPosition, effectiveSectionEnd, matrixMeshPairCount,
                matrixMeshPairsOffset, collisionGroups, collisionGroupsByIndex);

        int rawSubBlocksX = blockWidth / 4;
        int rawSubBlocksZ = blockLength / 4;
        RawCollisionObjectGroup[][] map = parseCollisionGrid(reader, dataStartPosition, effectiveSectionEnd,
                collisionMapOffset, zoneBlocksX, zoneBlocksZ, rawSubBlocksX, rawSubBlocksZ,
                matrixMeshPairCount, collisionGroups, collisionGroupsByIndex);

        return new ZoneCollisionData(
                zoneBlocksX, zoneBlocksZ, blockWidth, blockLength, rawSubBlocksX, rawSubBlocksZ, map);
    }

    private static void parseCollisionGroups(
            ByteReader reader,
            int dataStartPosition,
            int effectiveSectionEnd,
            int matrixMeshPairCount,
            int matrixMeshPairsOffset,
            List<RawCollisionObjectGroup> collisionGroups,
            Map<Integer, Integer> collisionGroupsByIndex
    ) {
        reader.setPosition(matrixMeshPairsOffset);
        Map<Integer, RawCollisionTransform> transformsByOffset = new HashMap<>();
        Map<Integer, RawCollisionMesh> meshesByOffset = new HashMap<>();

        for (int i = 0; i < matrixMeshPairCount; i++) {
            if ((long) reader.getPosition() + 4L > effectiveSectionEnd) {
                throw new IllegalStateException("Unexpected end of collision group header at index " + i);
            }
            int groupPos = reader.getPosition();
            collisionGroupsByIndex.put(groupPos, i);

            int groupSize = reader.next32() & 0x7FF;
            if ((long) reader.getPosition() + (long) groupSize * 8L + 4L > effectiveSectionEnd) {
                throw new IllegalStateException("Collision group objects out of range: size=" + groupSize);
            }

            List<RawCollisionObject> groupObjects = parseGroupObjects(
                    reader, dataStartPosition, groupSize, transformsByOffset, meshesByOffset);
            reader.next32(); // padding zero
            collisionGroups.add(new RawCollisionObjectGroup(groupPos, groupObjects));
        }
    }

    private static List<RawCollisionObject> parseGroupObjects(
            ByteReader reader,
            int dataStartPosition,
            int groupSize,
            Map<Integer, RawCollisionTransform> transformsByOffset,
            Map<Integer, RawCollisionMesh> meshesByOffset
    ) {
        List<RawCollisionObject> groupObjects = new ArrayList<>(groupSize);
        int byteCount = reader.getBytes().length;
        for (int j = 0; j < groupSize; j++) {
            int objPos = reader.getPosition();
            int matrixOffset = reader.next32() + dataStartPosition;
            int meshOffset = reader.next32() + dataStartPosition;
            int resumePos = reader.getPosition();

            RawCollisionTransform transform = transformsByOffset.computeIfAbsent(matrixOffset, off -> {
                if (off < 0 || (long) off + 0xC0L > byteCount) {
                    throw new IllegalStateException("Collision transform out of range at 0x" + Integer.toHexString(off));
                }
                reader.setPosition(off);
                return ZoneCollisionMeshParser.parseTransform(reader, off);
            });
            RawCollisionMesh mesh = meshesByOffset.computeIfAbsent(meshOffset, off -> {
                if (off < 0 || (long) off + 16L > byteCount) {
                    throw new IllegalStateException("Collision mesh out of range at 0x" + Integer.toHexString(off));
                }
                reader.setPosition(off);
                return ZoneCollisionMeshParser.parseCollisionMesh(reader, off, dataStartPosition);
            });

            reader.setPosition(resumePos);
            groupObjects.add(new RawCollisionObject(objPos, mesh, transform));
        }
        return groupObjects;
    }

    private static RawCollisionObjectGroup[][] parseCollisionGrid(
            ByteReader reader,
            int dataStartPosition,
            int effectiveSectionEnd,
            int collisionMapOffset,
            int zoneBlocksX,
            int zoneBlocksZ,
            int rawSubBlocksX,
            int rawSubBlocksZ,
            int matrixMeshPairCount,
            List<RawCollisionObjectGroup> collisionGroups,
            Map<Integer, Integer> collisionGroupsByIndex
    ) {
        int totalRows = Math.max(0, zoneBlocksZ) * Math.max(0, rawSubBlocksZ);
        int totalCols = Math.max(0, zoneBlocksX) * Math.max(0, rawSubBlocksX);
        if ((long) totalRows * totalCols > MAX_COLLISION_GRID_CELLS) {
            throw new IllegalStateException("Collision grid too large: " + totalCols + "x" + totalRows);
        }

        RawCollisionObjectGroup[][] map = new RawCollisionObjectGroup[totalRows][totalCols];
        if (totalRows <= 0 || totalCols <= 0 || matrixMeshPairCount <= 0) {
            return map;
        }
        if (collisionMapOffset < dataStartPosition || collisionMapOffset > effectiveSectionEnd) {
            throw new IllegalStateException("Collision map grid out of range at 0x" + Integer.toHexString(collisionMapOffset));
        }
        reader.setPosition(collisionMapOffset);
        int found = 0;
        for (int z = 0; z < totalRows && found < matrixMeshPairCount; z++) {
            int rowFound = readGridRow(reader, dataStartPosition, effectiveSectionEnd, map[z], totalCols,
                    matrixMeshPairCount - found, collisionGroups, collisionGroupsByIndex);
            if (rowFound < 0) {
                return map;
            }
            found += rowFound;
        }
        return map;
    }

    private static int readGridRow(
            ByteReader reader,
            int dataStartPosition,
            int effectiveSectionEnd,
            RawCollisionObjectGroup[] row,
            int totalCols,
            int remaining,
            List<RawCollisionObjectGroup> collisionGroups,
            Map<Integer, Integer> collisionGroupsByIndex
    ) {
        int found = 0;
        for (int x = 0; x < totalCols && found < remaining; x++) {
            if ((long) reader.getPosition() + 4L > effectiveSectionEnd) {
                return -1;
            }
            int offset = reader.next32();
            if (offset == 0) {
                continue;
            }
            found++;
            Integer groupIdx = collisionGroupsByIndex.get(offset + dataStartPosition);
            if (groupIdx != null) {
                row[x] = collisionGroups.get(groupIdx);
            }
        }
        return found;
    }
}

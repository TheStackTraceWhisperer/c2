package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.Vec3f;
import catalyst.dat.model.ZoneSpacePartitionBounds;
import catalyst.dat.model.ZoneSpacePartitionNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for {@code S1C_ZoneDef} octree/quadtree space-partition trees.
 */
final class ZoneSpacePartitionParser {

    static final int MAX_SPACE_TREE_DEPTH = 64;
    static final int MIN_SPACE_NODE_BYTES = 8 * 12 + 24;

    private ZoneSpacePartitionParser() {
    }

    static ZoneSpacePartitionNode parseTree(ByteReader byteReader, int sectionEnd, SectionHeader header) {
        int available = Math.max(0, sectionEnd - header.getDataStartPosition());
        int[] nodeBudget = {2 * (available / MIN_SPACE_NODE_BYTES) + 16};
        return parseNode(byteReader, sectionEnd, header, 0, nodeBudget);
    }

    private static ZoneSpacePartitionNode parseNode(ByteReader byteReader, int sectionEnd,
                                                  SectionHeader header, int depth, int[] nodeBudget) {
        if (depth > MAX_SPACE_TREE_DEPTH) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Zone space tree deeper than "
                    + MAX_SPACE_TREE_DEPTH);
        }
        if (--nodeBudget[0] < 0) {
            throw new IllegalStateException("[" + header.getSectionId() + "] Zone space tree has too many nodes (cycle?)");
        }
        ZoneSpacePartitionBounds bounds = readBounds(byteReader, sectionEnd, header.getSectionId());
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 24, "zone space tree node header", header.getSectionId());
        int idxRef = byteReader.next32();
        int indexCount = byteReader.next32();
        boolean leafNode = indexCount > 0;
        int idxFileRef = leafNode ? idxRef + header.getDataStartPosition() : 0;
        int[] childOffsets = readChildOffsets(byteReader, header.getSectionId());

        List<ZoneSpacePartitionNode> children = readChildren(byteReader, sectionEnd, header, depth, nodeBudget, childOffsets);
        List<Integer> containedObjects = leafNode
                ? readContainedObjects(byteReader, sectionEnd, header.getSectionId(), idxFileRef, indexCount)
                : List.of();
        return new ZoneSpacePartitionNode(leafNode, containedObjects, bounds, children);
    }

    private static ZoneSpacePartitionBounds readBounds(ByteReader byteReader, int sectionEnd, String sectionId) {
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 12, "zone space tree vector", sectionId);
            Vec3f point = DatBinaryUtils.readVec3f(byteReader);
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }
        return new ZoneSpacePartitionBounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static int[] readChildOffsets(ByteReader byteReader, String sectionId) {
        int[] childOffsets = new int[4];
        for (int i = 0; i < 4; i++) {
            childOffsets[i] = byteReader.next32();
        }
        DatBinaryUtils.expectZero(byteReader.next32(), sectionId, "zone space tree");
        DatBinaryUtils.expectZero(byteReader.next32(), sectionId, "zone space tree");
        return childOffsets;
    }

    private static List<ZoneSpacePartitionNode> readChildren(ByteReader byteReader, int sectionEnd,
                                                             SectionHeader header, int depth,
                                                             int[] nodeBudget, int[] childOffsets) {
        List<ZoneSpacePartitionNode> children = new ArrayList<>(4);
        for (int childOffset : childOffsets) {
            if (childOffset == 0) {
                children.add(null);
            } else {
                byteReader.setPosition(childOffset + header.getDataStartPosition());
                children.add(parseNode(byteReader, sectionEnd, header, depth + 1, nodeBudget));
            }
        }
        return children;
    }

    private static List<Integer> readContainedObjects(ByteReader byteReader, int sectionEnd, String sectionId,
                                                      int idxFileRef, int indexCount) {
        byteReader.setPosition(idxFileRef);
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, indexCount, 4, "zone leaf object indices", sectionId);
        List<Integer> containedObjects = new ArrayList<>(indexCount);
        for (int i = 0; i < indexCount; i++) {
            DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 4, "zone leaf object index", sectionId);
            containedObjects.add(byteReader.next32());
        }
        return List.copyOf(containedObjects);
    }
}

package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.model.SkeletonMeshResource;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.WeightedMeshResource;

/**
 * Package-private facade for skeleton and mesh DAT sections:
 * {@link SectionType#S25_WeightedMesh}, {@link SectionType#S29_Skeleton},
 * {@link SectionType#S2A_SkeletonMesh}, and {@link SectionType#S2B_SkeletonAnimation}.
 */
final class SkeletonSectionParser {

    private SkeletonSectionParser() {
    }

    static WeightedMeshResource parseWeightedMesh(
            SectionHeader header, ByteReader byteReader, boolean zoneResourceDat) {
        return WeightedMeshSectionParser.parseWeightedMesh(header, byteReader, zoneResourceDat);
    }

    static SkeletonResource parseSkeleton(SectionHeader header, ByteReader byteReader) {
        return WeightedMeshSectionParser.parseSkeleton(header, byteReader);
    }

    static SkeletonMeshResource parseSkeletonMesh(SectionHeader header, ByteReader byteReader) {
        return SkeletonMeshSectionParser.parseSkeletonMesh(header, byteReader);
    }

    static SkeletonAnimationResource parseSkeletonAnimation(SectionHeader header, ByteReader byteReader) {
        return SkeletonAnimationSectionParser.parseSkeletonAnimation(header, byteReader);
    }
}

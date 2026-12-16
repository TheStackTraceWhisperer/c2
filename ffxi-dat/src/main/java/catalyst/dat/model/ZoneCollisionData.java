package catalyst.dat.model;

/**
 * Raw parsed spatial collision grid extracted from a zone DAT {@code S1C_ZoneDef} section.
 */
public record ZoneCollisionData(
        int numBlocksWide,
        int numBlocksLong,
        int blockWidth,
        int blockLength,
        int subBlocksX,
        int subBlocksZ,
        RawCollisionObjectGroup[][] grid
) {
}

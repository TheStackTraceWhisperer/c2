package catalyst.dat.model;

/**
 * Raw parsed collision triangle extracted from an FFXI {@code S1C_ZoneDef} mesh.
 */
public record RawCollisionTriangle(
        float v0x, float v0y, float v0z,
        float v1x, float v1y, float v1z,
        float v2x, float v2y, float v2z,
        float nx, float ny, float nz,
        int triFlags,
        int terrainIndex
) {
}

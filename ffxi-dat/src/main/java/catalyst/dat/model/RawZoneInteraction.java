package catalyst.dat.model;

/**
 * Raw RID interaction record extracted from section {@code 0x36} of an FFXI zone DAT.
 */
public record RawZoneInteraction(
        float posX, float posY, float posZ,
        float rotX, float rotY, float rotZ,
        float sizeX, float sizeY, float sizeZ,
        String sourceId,
        String destId,
        int param,
        int mapId,
        int flags,
        short floor0,
        short floor1
) {
}

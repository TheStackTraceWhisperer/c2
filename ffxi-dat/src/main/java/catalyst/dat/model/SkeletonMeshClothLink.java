package catalyst.dat.model;

public record SkeletonMeshClothLink(
        SkeletonMeshClothLinkVertex vertexA,
        SkeletonMeshClothLinkVertex vertexB,
        float baseLinkLength
) {
}

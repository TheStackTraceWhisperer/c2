package catalyst.dat.model;

public record SkeletonBoundingBox(
        float yMax,
        float yMin,
        float xMax,
        float xMin,
        float zMax,
        float zMin
) {
}

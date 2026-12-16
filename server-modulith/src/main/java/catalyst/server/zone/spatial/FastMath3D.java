package catalyst.server.zone.spatial;

public final class FastMath3D {

  private FastMath3D() {}

  /**
   * Swept line-segment vs Oriented Bounding Box (OBB) intersection rotated around the Y axis.
   */
  public static boolean lineSegmentIntersectsObb(
    float sX, float sY, float sZ,
    float eX, float eY, float eZ,
    float cX, float cY, float cZ,
    float extX, float extY, float extZ,
    float yawDegrees) {

    double rad = Math.toRadians(-yawDegrees);
    float cos = (float) Math.cos(rad);
    float sin = (float) Math.sin(rad);

    float dsX = sX - cX;
    float dsZ = sZ - cZ;
    float localStartX = dsX * cos - dsZ * sin;
    float localStartY = sY - cY;
    float localStartZ = dsX * sin + dsZ * cos;

    float deX = eX - cX;
    float deZ = eZ - cZ;
    float localEndX = deX * cos - deZ * sin;
    float localEndY = eY - cY;
    float localEndZ = deX * sin + deZ * cos;

    return lineSegmentIntersectsAabb(
      localStartX, localStartY, localStartZ,
      localEndX, localEndY, localEndZ,
      -extX, -extY, -extZ,
      extX, extY, extZ
    );
  }

  public static boolean lineSegmentIntersectsAabb(
    float startX, float startY, float startZ,
    float endX, float endY, float endZ,
    float minX, float minY, float minZ,
    float maxX, float maxY, float maxZ) {

    float[] tRange = {0.0f, 1.0f};
    return clipAxis(startX, endX - startX, minX, maxX, tRange)
      && clipAxis(startY, endY - startY, minY, maxY, tRange)
      && clipAxis(startZ, endZ - startZ, minZ, maxZ, tRange);
  }

  private static boolean clipAxis(float start, float dir, float min, float max, float[] tRange) {
    if (Math.abs(dir) < 1e-7f) {
      return start >= min && start <= max;
    }
    float invD = 1.0f / dir;
    float t1 = (min - start) * invD;
    float t2 = (max - start) * invD;
    float lo = Math.min(t1, t2);
    float hi = Math.max(t1, t2);
    tRange[0] = Math.max(tRange[0], lo);
    tRange[1] = Math.min(tRange[1], hi);
    return tRange[0] <= tRange[1];
  }
}

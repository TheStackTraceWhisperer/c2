package catalyst.sim.collision;


import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.geometry.Vector3f;
import java.util.Optional;

/**
 * Sphere-triangle collision primitives matching retail FFXI swept-sphere math
 * (closest point on triangle, intersection test, and half-chord push-out with 0.2f Y damping).
 */
public final class SphereTriangleCollider {

    public static final float FLOOR_NORMAL_Y_MIN = 0.708f;
    public static final float WALL_Y_DAMPING = 0.2f;
    private static final float DIST_EPSILON = 0.001f;
    private static final float EDGE_OUTSIDE_TOLERANCE = 1e-4f;
    private static final float WALL_RISER_MARGIN = 0.002f;

    private SphereTriangleCollider() {
    }

    public static Vector3f closestPointOnTriangle(Vector3f point, CollisionTriangle tri) {
        return closestPointOnTriangle(point, tri.v0(), tri.v1(), tri.v2());
    }

    /**
     * Computes the closest point on triangle {@code (a, b, c)} to {@code p} using Voronoi regions.
     */
    public static Vector3f closestPointOnTriangle(Vector3f p, Vector3f a, Vector3f b, Vector3f c) {
        Vector3f ab = b.sub(a);
        Vector3f ac = c.sub(a);
        Vector3f ap = p.sub(a);
        float d1 = ab.dot(ap);
        float d2 = ac.dot(ap);
        if (d1 <= 0.0f && d2 <= 0.0f) {
            return a;
        }

        Vector3f bp = p.sub(b);
        float d3 = ab.dot(bp);
        float d4 = ac.dot(bp);
        if (d3 >= 0.0f && d4 <= d3) {
            return b;
        }

        float vc = d1 * d4 - d3 * d2;
        if (vc <= 0.0f && d1 >= 0.0f && d3 <= 0.0f) {
            float v = d1 / (d1 - d3);
            return a.add(ab.mul(v));
        }

        Vector3f cp = p.sub(c);
        float d5 = ab.dot(cp);
        float d6 = ac.dot(cp);
        if (d6 >= 0.0f && d5 <= d6) {
            return c;
        }

        float vb = d5 * d2 - d1 * d6;
        if (vb <= 0.0f && d2 >= 0.0f && d6 <= 0.0f) {
            float w = d2 / (d2 - d6);
            return a.add(ac.mul(w));
        }

        return closestOnEdgeBcOrInterior(a, b, c, ab, ac, d3, d4, d5, d6, vc, vb);
    }

    private static Vector3f closestOnEdgeBcOrInterior(
            Vector3f a, Vector3f b, Vector3f c,
            Vector3f ab, Vector3f ac,
            float d3, float d4, float d5, float d6,
            float vc, float vb
    ) {
        float va = d3 * d6 - d5 * d4;
        if (va <= 0.0f && (d4 - d3) >= 0.0f && (d5 - d6) >= 0.0f) {
            float w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            return b.add(c.sub(b).mul(w));
        }
        float denom = 1.0f / (va + vb + vc);
        float v = vb * denom;
        float w = vc * denom;
        return a.add(ab.mul(v)).add(ac.mul(w));
    }

    public static boolean intersectsSphere(CollisionTriangle tri, Vector3f center, float radius) {
        if (tri == null || center == null || radius <= 0.0f) {
            return false;
        }
        Vector3f closest = closestPointOnTriangle(center, tri);
        return closest.distanceSquared(center) <= radius * radius;
    }

    public static boolean isPointInTriangle(Vector3f a, Vector3f b, Vector3f c, Vector3f p, Vector3f n) {
        Vector3f geometricNormal = b.sub(a).cross(c.sub(a));
        Vector3f ref = geometricNormal.lengthSquared() > 1e-12f ? geometricNormal : n;
        return edgeInside(a, b, p, ref) && edgeInside(b, c, p, ref) && edgeInside(c, a, p, ref);
    }

    private static boolean edgeInside(Vector3f s, Vector3f e, Vector3f p, Vector3f ref) {
        Vector3f cross = e.sub(s).cross(p.sub(s));
        return cross.dot(ref) >= -EDGE_OUTSIDE_TOLERANCE;
    }

    public static boolean touchesEdge(Vector3f a, Vector3f b, Vector3f p, float radiusSq) {
        Vector3f d = p.sub(a);
        Vector3f e = b.sub(a);
        float len = e.length();
        if (len < 1e-6f) {
            return false;
        }
        float t = d.dot(e) / len;
        return t >= 0.0f && t <= len && (radiusSq - (d.lengthSquared() - t * t)) >= 0.0f;
    }

    /**
     * Computes the retail half-chord wall push-out vector (with {@value #WALL_Y_DAMPING} Y damping)
     * for a sphere at {@code center} with {@code radius}, or empty if no wall push is needed.
     */
    public static Optional<Vector3f> computeWallPushOut(CollisionTriangle tri, Vector3f center, float radius) {
        if (tri == null || center == null || radius <= 0.0f) {
            return Optional.empty();
        }
        Vector3f n = tri.normal();
        float nn = n.lengthSquared();
        if (nn < 1e-12f) {
            return Optional.empty();
        }
        Vector3f foot = center.add(n.mul(tri.v0().sub(center).dot(n) / nn));
        float r2 = radius * radius;
        if (!isPointOrEdgeInSphere(tri, foot, center, n, r2)) {
            return Optional.empty();
        }
        float d2 = foot.distanceSquared(center);
        if (d2 > r2 - DIST_EPSILON) {
            return Optional.empty();
        }
        float top = center.y() - WALL_RISER_MARGIN;
        if (tri.v0().y() >= top && tri.v1().y() >= top && tri.v2().y() >= top) {
            return Optional.empty();
        }
        Vector3f away = center.sub(foot);
        float len = away.length();
        if (len <= 1e-6f || away.dot(n) < 0.0f) {
            return Optional.empty();
        }
        float push = (float) Math.sqrt(Math.max(0.0f, r2 - d2));
        Vector3f delta = away.div(len).mul(push);
        return Optional.of(new Vector3f(delta.x(), delta.y() * WALL_Y_DAMPING, delta.z()));
    }

    public static boolean isPointOrEdgeInSphere(
            CollisionTriangle tri, Vector3f foot, Vector3f center, Vector3f normal, float radiusSq) {
        return isPointInTriangle(tri.v0(), tri.v1(), tri.v2(), foot, normal)
                || touchesEdge(tri.v0(), tri.v1(), center, radiusSq)
                || touchesEdge(tri.v1(), tri.v2(), center, radiusSq)
                || touchesEdge(tri.v2(), tri.v0(), center, radiusSq);
    }
}

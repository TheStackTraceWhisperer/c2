package catalyst.sim.movement;


import catalyst.sim.collision.CollisionObject;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.DynamicCollisionRegistry;
import catalyst.sim.geometry.BoundingBox;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.collision.SphereTriangleCollider;
import catalyst.sim.geometry.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Gathers static, late-resolved, and dynamic door triangles overlapping a swept sphere path.
 */
final class SweptSphereCandidates {

    private static final int MAX_CANDIDATES = 0x3FC;
    private static final float DIST_EPSILON = 0.001f;
    private static final float HEAD_CLEARANCE = 0.3f;
    private static final float RISER_CLEARANCE = 0.002f;

    private SweptSphereCandidates() {
    }

    static void applyFloorOrCeiling(
            SweptSphereMarch.SweepState sw,
            CollisionTriangle tri,
            Vector3f foot,
            Vector3f n,
            float nn,
            Vector3f p,
            float r,
            boolean inside
    ) {
        float r2 = r * r;
        float d2;
        float targetCenterY;
        if (inside) {
            d2 = foot.distanceSquared(p);
            targetCenterY = n.y() < 0.0f ? computeTangentCenterY(tri, n, nn, p, r) : p.y();
        } else {
            Vector3f closest = SphereTriangleCollider.closestPointOnTriangle(p, tri);
            d2 = closest.distanceSquared(p);
            targetCenterY = n.y() < 0.0f ? computeEdgeCenterY(closest, p, r2) : p.y();
            if (!Float.isFinite(targetCenterY)) {
                return;
            }
        }
        if (d2 > r2 - DIST_EPSILON) {
            return;
        }
        recordFloorContact(sw, tri, n, p, d2, targetCenterY);
    }

    private static float computeTangentCenterY(
            CollisionTriangle tri, Vector3f n, float nn, Vector3f p, float r) {
        float nyUnit = n.y() / (float) Math.sqrt(nn);
        float planeY = tri.v0().y()
                - (n.x() * (p.x() - tri.v0().x()) + n.z() * (p.z() - tri.v0().z())) / n.y();
        return planeY + r / nyUnit;
    }

    private static float computeEdgeCenterY(Vector3f closest, Vector3f p, float r2) {
        float dx = p.x() - closest.x();
        float dz = p.z() - closest.z();
        float horizDistSq = dx * dx + dz * dz;
        if (horizDistSq >= r2) {
            return Float.NaN;
        }
        return closest.y() - (float) Math.sqrt(r2 - horizDistSq);
    }

    private static void recordFloorContact(
            SweptSphereMarch.SweepState sw,
            CollisionTriangle tri,
            Vector3f n,
            Vector3f p,
            float d2,
            float targetCenterY
    ) {
        float top = p.y() - HEAD_CLEARANCE;
        if (d2 < sw.bestFloor && (top < tri.v0().y() || top < tri.v1().y() || top < tri.v2().y())) {
            if (n.y() < 0.0f) {
                sw.out = new Vector3f(sw.out.x(), targetCenterY, sw.out.z());
                sw.floorTouched = true;
                sw.floorFixed = true;
                sw.floorNormal = n;
            }
            sw.bestFloor = d2;
        }
    }

    static void applyWallPush(
            SweptSphereMarch.SweepState sw,
            CollisionTriangle tri,
            Vector3f foot,
            Vector3f n,
            Vector3f p,
            float r2,
            float d2
    ) {
        float top = p.y() - RISER_CLEARANCE;
        if (d2 >= sw.bestWall || (tri.v0().y() >= top && tri.v1().y() >= top && tri.v2().y() >= top)) {
            return;
        }
        Vector3f away = p.sub(foot);
        float len = away.length();
        if (len <= 1e-6f || away.dot(n) < 0.0f) {
            return;
        }
        float push = (float) Math.sqrt(Math.max(0.0f, r2 - d2));
        Vector3f delta = away.div(len).mul(push);
        sw.out = new Vector3f(
                p.x() + delta.x(),
                p.y() + delta.y() * SphereTriangleCollider.WALL_Y_DAMPING,
                p.z() + delta.z()
        );
        sw.wall = true;
        sw.anyWall = true;
        sw.wallNormal = n;
        sw.bestWall = d2;
    }

    static List<CollisionTriangle> gather(
            CollisionMap map,
            DynamicCollisionRegistry dynamicRegistry,
            SweepMoveConfig config,
            Vector3f s,
            Vector3f e
    ) {
        float pad = config.radius() * 1.75f;
        BoundingBox sweptBox = new BoundingBox(
                new Vector3f(Math.min(s.x(), e.x()) - pad, Math.min(s.y(), e.y()) - pad, Math.min(s.z(), e.z()) - pad),
                new Vector3f(Math.max(s.x(), e.x()) + pad, Math.max(s.y(), e.y()) + pad, Math.max(s.z(), e.z()) + pad)
        );
        List<CollisionTriangle> result = new ArrayList<>();
        List<CollisionTriangle> lateTriangles = new ArrayList<>();
        if (map != null) {
            collectMapCandidates(map, sweptBox, result, lateTriangles);
        }
        result.addAll(lateTriangles);
        if (dynamicRegistry != null && result.size() < MAX_CANDIDATES) {
            appendDynamicTriangles(dynamicRegistry, sweptBox, result);
        }
        return result;
    }

    private static void appendDynamicTriangles(
            DynamicCollisionRegistry dynamicRegistry, BoundingBox sweptBox, List<CollisionTriangle> result) {
        for (CollisionTriangle tri : dynamicRegistry.activeDoorTrianglesInBounds(sweptBox)) {
            if (result.size() >= MAX_CANDIDATES) {
                break;
            }
            result.add(tri);
        }
    }

    private static void collectMapCandidates(
            CollisionMap map,
            BoundingBox sweptBox,
            List<CollisionTriangle> early,
            List<CollisionTriangle> late
    ) {
        float minY = sweptBox.min().y();
        float maxY = sweptBox.max().y();
        List<CollisionObject> objects = map.getObjectsAlongSegment(
                sweptBox.min().x(), sweptBox.min().z(), sweptBox.max().x(), sweptBox.max().z());
        for (CollisionObject obj : objects) {
            CollisionTransform xf = obj.transform();
            if (xf.yMax() < minY || xf.yMin() > maxY || !obj.worldSpaceBoundingBox().intersects(sweptBox)) {
                continue;
            }
            List<CollisionTriangle> target = xf.isLateResolved() ? late : early;
            for (CollisionTriangle tri : obj.worldSpaceTriangles()) {
                if (early.size() + late.size() >= MAX_CANDIDATES) {
                    return;
                }
                if (triangleIntersectsBox(tri, sweptBox)) {
                    target.add(tri);
                }
            }
        }
    }

    private static boolean triangleIntersectsBox(CollisionTriangle tri, BoundingBox box) {
        Vector3f v0 = tri.v0();
        Vector3f v1 = tri.v1();
        Vector3f v2 = tri.v2();
        Vector3f min = box.min();
        Vector3f max = box.max();
        return axisOverlaps(v0.x(), v1.x(), v2.x(), min.x(), max.x())
                && axisOverlaps(v0.y(), v1.y(), v2.y(), min.y(), max.y())
                && axisOverlaps(v0.z(), v1.z(), v2.z(), min.z(), max.z());
    }

    private static boolean axisOverlaps(float a, float b, float c, float boxMin, float boxMax) {
        float triMax = Math.max(a, Math.max(b, c));
        if (triMax < boxMin) {
            return false;
        }
        float triMin = Math.min(a, Math.min(b, c));
        return triMin <= boxMax;
    }
}

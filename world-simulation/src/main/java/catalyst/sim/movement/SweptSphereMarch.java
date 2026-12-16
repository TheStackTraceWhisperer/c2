package catalyst.sim.movement;


import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.DynamicCollisionRegistry;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.sim.collision.SphereTriangleCollider;
import catalyst.sim.geometry.Vector3f;

import java.util.List;

/**
 * Low-level swept-sphere marcher and multi-round push-out resolver matching retail {@code FUN_101679c0}.
 */
final class SweptSphereMarch {

    private static final float DIST_EPSILON = 0.001f;
    private static final int MAX_SEGMENTS = 8;
    private static final int MAX_MARCH_STEPS = 64;

    record SweepOutcome(
            Vector3f position,
            boolean hitWall,
            boolean hitFloor,
            boolean rolledBack,
            Vector3f floorNormal
    ) {
    }

    static final class SweepState {
        Vector3f out;
        boolean first = true;
        boolean wall;
        boolean anyWall;
        boolean floorFixed;
        boolean floorTouched;
        float bestFloor = Float.MAX_VALUE;
        float bestWall = Float.MAX_VALUE;
        Vector3f floorNormal = Vector3f.UP;
        Vector3f wallNormal = Vector3f.ZERO;

        SweepState(Vector3f startCenter) {
            this.out = startCenter;
        }
    }

    private SweptSphereMarch() {
    }

    static SweepOutcome sweep(
            CollisionMap map,
            DynamicCollisionRegistry dynamicRegistry,
            SweepMoveConfig config,
            Vector3f from,
            Vector3f to
    ) {
        float dx = to.x() - from.x();
        float dz = to.z() - from.z();
        float horizLen = (float) Math.hypot(dx, dz);
        if (!Float.isFinite(horizLen)) {
            return new SweepOutcome(from, false, false, false, Vector3f.UP);
        }
        int segments = Math.min(MAX_SEGMENTS, 1 + (int) (horizLen / config.subSegmentLength()));
        if (segments < 2) {
            return sweepOnce(map, dynamicRegistry, config, from, to);
        }

        Vector3f step = to.sub(from).div(segments);
        Vector3f current = from;
        boolean anyWall = false;
        for (int i = 1; i < segments; i++) {
            SweepOutcome seg = sweepOnce(map, dynamicRegistry, config, current, current.add(step));
            anyWall |= seg.hitWall();
            if (seg.hitFloor() || seg.rolledBack()) {
                return new SweepOutcome(seg.position(), anyWall, seg.hitFloor(), seg.rolledBack(), seg.floorNormal());
            }
            current = seg.position();
        }
        SweepOutcome tail = sweepOnce(map, dynamicRegistry, config, current, to);
        return new SweepOutcome(tail.position(), anyWall || tail.hitWall(), tail.hitFloor(), tail.rolledBack(),
                tail.floorNormal());
    }

    static SweepOutcome sweepOnce(
            CollisionMap map,
            DynamicCollisionRegistry dynamicRegistry,
            SweepMoveConfig config,
            Vector3f from,
            Vector3f to
    ) {
        float r = config.radius();
        Vector3f s = new Vector3f(from.x(), from.y() - r, from.z());
        float rawEy = to.y() - r;
        float ey = (Math.abs(s.y() - rawEy) < 1e-6f) ? (rawEy + 0.001f) : rawEy;
        Vector3f e = new Vector3f(to.x(), ey, to.z());

        Vector3f diff = e.sub(s);
        float len = diff.length();
        if (!Float.isFinite(len) || len < 1e-6f) {
            return new SweepOutcome(from, false, false, false, Vector3f.UP);
        }
        Vector3f fz = diff.div(len);

        List<CollisionTriangle> candidates = SweptSphereCandidates.gather(map, dynamicRegistry, config, s, e);
        SweepState sw = new SweepState(s);
        boolean pureDown = fz.y() > 0.99f;
        float stoppedT = marchForward(sw, candidates, config, s, fz, len, pureDown);
        boolean rolledBack = resolveInPlace(sw, candidates, config, fz);
        if (rolledBack) {
            return new SweepOutcome(from, sw.anyWall, sw.floorTouched, true, sw.floorNormal);
        }
        if (sw.anyWall && stoppedT < len && sw.wallNormal.lengthSquared() > 1e-6f) {
            slideAlongWall(sw, candidates, config, e.sub(s.add(fz.mul(stoppedT))));
        }
        Vector3f feet = new Vector3f(sw.out.x(), sw.out.y() + r, sw.out.z());
        return new SweepOutcome(feet, sw.anyWall, sw.floorTouched, false, sw.floorNormal);
    }

    private static void slideAlongWall(
            SweepState sw,
            List<CollisionTriangle> candidates,
            SweepMoveConfig config,
            Vector3f remaining
    ) {
        Vector3f wn = sw.wallNormal.normalize();
        Vector3f slide = remaining.sub(wn.mul(remaining.dot(wn)));
        float slideLen = slide.length();
        if (slideLen < 1e-4f) {
            return;
        }
        Vector3f slideStart = sw.out;
        Vector3f slideDir = slide.div(slideLen);
        sw.first = true;
        marchForward(sw, candidates, config, slideStart, slideDir, slideLen, false);
        resolveInPlace(sw, candidates, config, slideDir);
    }

    private static float marchForward(
            SweepState sw,
            List<CollisionTriangle> candidates,
            SweepMoveConfig config,
            Vector3f s,
            Vector3f fz,
            float len,
            boolean pureDown
    ) {
        float t = 0.0f;
        float step = Math.max(0.05f, config.marchStep());
        for (int iter = 0; iter < MAX_MARCH_STEPS; iter++) {
            Vector3f p = s.add(fz.mul(t));
            sw.bestFloor = Float.MAX_VALUE;
            sw.bestWall = Float.MAX_VALUE;
            sw.wall = false;
            sw.out = new Vector3f(p.x(), sw.floorFixed ? sw.out.y() : p.y(), p.z());

            for (CollisionTriangle tri : candidates) {
                testFace(sw, tri, p, fz, config);
            }
            if (t >= len || sw.wall || (pureDown && sw.floorFixed)) {
                return t;
            }
            t = Math.min(len, t + step);
        }
        return t;
    }

    private static boolean resolveInPlace(
            SweepState sw,
            List<CollisionTriangle> candidates,
            SweepMoveConfig config,
            Vector3f fz
    ) {
        sw.first = false;
        for (int round = 0; round < 4; round++) {
            sw.wall = false;
            sw.floorFixed = false;
            sw.bestFloor = Float.MAX_VALUE;
            sw.bestWall = Float.MAX_VALUE;
            Vector3f p = sw.out;
            for (CollisionTriangle tri : candidates) {
                testFace(sw, tri, p, fz, config);
            }
            if (!sw.wall && !sw.floorFixed) {
                return false;
            }
            if (round > 2) {
                return true;
            }
        }
        return false;
    }

    private static void testFace(
            SweepState sw,
            CollisionTriangle tri,
            Vector3f p,
            Vector3f fz,
            SweepMoveConfig config
    ) {
        Vector3f n = tri.normal();
        if (sw.first && n.dot(fz) > 0.0f) {
            return;
        }
        float nn = n.lengthSquared();
        if (nn < 1e-12f) {
            return;
        }
        Vector3f foot = p.add(n.mul(tri.v0().sub(p).dot(n) / nn));
        float r = config.radius();
        float r2 = r * r;
        boolean inside = SphereTriangleCollider.isPointInTriangle(tri.v0(), tri.v1(), tri.v2(), foot, n);
        boolean onEdge = !inside && touchesAnyEdge(tri, p, r2);
        if (!inside && !onEdge) {
            return;
        }
        if (!tri.flags().isHitWall() && Math.abs(n.y()) > config.floorNormalYMin()) {
            SweptSphereCandidates.applyFloorOrCeiling(sw, tri, foot, n, nn, p, r, inside);
            return;
        }
        float d2 = foot.distanceSquared(p);
        if (d2 <= r2 - DIST_EPSILON) {
            SweptSphereCandidates.applyWallPush(sw, tri, foot, n, p, r2, d2);
        }
    }

    private static boolean touchesAnyEdge(CollisionTriangle tri, Vector3f p, float r2) {
        return SphereTriangleCollider.touchesEdge(tri.v0(), tri.v1(), p, r2)
                || SphereTriangleCollider.touchesEdge(tri.v1(), tri.v2(), p, r2)
                || SphereTriangleCollider.touchesEdge(tri.v2(), tri.v0(), p, r2);
    }
}

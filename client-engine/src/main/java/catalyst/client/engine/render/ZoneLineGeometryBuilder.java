package catalyst.client.engine.render;

import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.RayHit;
import catalyst.sim.geometry.Vector3f;
import catalyst.sim.volume.ZoneInteraction;

import java.util.List;
import java.util.Optional;

/**
 * Package-private CPU geometry builder for active retail zone-line thresholds
 * extracted from {@link ZoneLineRenderer}.
 */
final class ZoneLineGeometryBuilder {

    static final float FLOOR_OFFSET_UP_Y = -0.05f;
    static final float SAMPLE_STEP_METERS = 0.5f;
    static final int MIN_SPAN_SEGMENTS = 8;
    static final int MAX_SPAN_SEGMENTS = 64;
    static final float TICK_HALF_DEPTH_CAP = 0.75f;
    static final float TICK_HEIGHT_UP_Y = -0.60f;
    static final int FLOATS_PER_VERTEX = 7;

    private static final float LINE_R = 0.20f;
    private static final float LINE_G = 0.95f;
    private static final float LINE_B = 1.00f;
    private static final float LINE_A = 0.95f;
    private static final float TICK_A = 0.55f;

    private record SpanFrame(
            float spanDirX, float spanDirZ,
            float normDirX, float normDirZ,
            float halfSpan, float halfDepth
    ) {
        static SpanFrame from(Vector3f ori, Vector3f size) {
            float cos = (float) Math.cos(ori.y());
            float sin = (float) Math.sin(ori.y());
            float sizeX = Math.abs(size.x());
            float sizeZ = Math.abs(size.z());
            if (sizeX >= sizeZ) {
                return new SpanFrame(cos, -sin, sin, cos,
                        Math.max(0.5f, sizeX * 0.5f), Math.max(0.5f, sizeZ * 0.5f));
            }
            return new SpanFrame(sin, cos, cos, -sin,
                    Math.max(0.5f, sizeZ * 0.5f), Math.max(0.5f, sizeX * 0.5f));
        }
    }

    private ZoneLineGeometryBuilder() {
    }

    static float[] buildZoneLineVertices(List<ZoneInteraction> interactions, CollisionMap collisionMap) {
        if (interactions == null || interactions.isEmpty()) {
            return new float[0];
        }
        FloatArrayBuilder builder = new FloatArrayBuilder(512);
        for (ZoneInteraction zi : interactions) {
            if (zi == null || !zi.isZoneLine() || zi.isMogHouse() || zi.getTargetZoneId() == null) {
                continue;
            }
            appendZoneLine(builder, zi, collisionMap);
        }
        return builder.toArray();
    }

    private static void appendZoneLine(FloatArrayBuilder out, ZoneInteraction zi, CollisionMap collisionMap) {
        Vector3f pos = zi.getPosition();
        Vector3f ori = zi.getOrientation();
        Vector3f size = zi.getSize();
        if (pos == null || ori == null || size == null) {
            return;
        }
        SpanFrame frame = SpanFrame.from(ori, size);
        int segments = Math.clamp(
                (int) Math.ceil((frame.halfSpan() * 2.0f) / SAMPLE_STEP_METERS),
                MIN_SPAN_SEGMENTS, MAX_SPAN_SEGMENTS);
        float[] xs = new float[segments + 1];
        float[] ys = new float[segments + 1];
        float[] zs = new float[segments + 1];

        sampleSpanVertices(pos, frame, segments, collisionMap, xs, ys, zs);
        appendSpanSegments(out, segments, xs, ys, zs);
        appendEndpointTicks(out, frame, pos.y(), segments, collisionMap, xs, ys, zs);
    }

    private static void sampleSpanVertices(
            Vector3f pos, SpanFrame frame, int segments, CollisionMap collisionMap,
            float[] xs, float[] ys, float[] zs
    ) {
        for (int i = 0; i <= segments; i++) {
            float t = -frame.halfSpan() + (2.0f * frame.halfSpan() * ((float) i / (float) segments));
            float wx = pos.x() + frame.spanDirX() * t;
            float wz = pos.z() + frame.spanDirZ() * t;
            xs[i] = wx;
            ys[i] = sampleFloorY(collisionMap, wx, pos.y(), wz) + FLOOR_OFFSET_UP_Y;
            zs[i] = wz;
        }
    }

    private static void appendSpanSegments(
            FloatArrayBuilder out, int segments, float[] xs, float[] ys, float[] zs
    ) {
        for (int i = 0; i < segments; i++) {
            out.addSegment(xs[i], ys[i], zs[i], xs[i + 1], ys[i + 1], zs[i + 1],
                    LINE_R, LINE_G, LINE_B, LINE_A);
        }
    }

    private static void appendEndpointTicks(
            FloatArrayBuilder out, SpanFrame frame, float fallbackY, int segments,
            CollisionMap collisionMap, float[] xs, float[] ys, float[] zs
    ) {
        float tickDepth = Math.min(frame.halfDepth(), TICK_HALF_DEPTH_CAP);
        for (int idx : new int[]{0, segments}) {
            float ex = xs[idx];
            float ey = ys[idx];
            float ez = zs[idx];
            float nx0 = ex - frame.normDirX() * tickDepth;
            float nz0 = ez - frame.normDirZ() * tickDepth;
            float ny0 = sampleFloorY(collisionMap, nx0, fallbackY, nz0) + FLOOR_OFFSET_UP_Y;
            float nx1 = ex + frame.normDirX() * tickDepth;
            float nz1 = ez + frame.normDirZ() * tickDepth;
            float ny1 = sampleFloorY(collisionMap, nx1, fallbackY, nz1) + FLOOR_OFFSET_UP_Y;
            out.addSegment(nx0, ny0, nz0, nx1, ny1, nz1, LINE_R, LINE_G, LINE_B, TICK_A);
            out.addSegment(ex, ey, ez, ex, ey + TICK_HEIGHT_UP_Y, ez, LINE_R, LINE_G, LINE_B, TICK_A);
        }
    }

    private static float sampleFloorY(CollisionMap collisionMap, float x, float fallbackY, float z) {
        if (collisionMap == null) {
            return fallbackY;
        }
        Optional<RayHit> hit = collisionMap.raycastFloor(new Vector3f(x, fallbackY, z), 8.0f, 32.0f, true);
        if (hit.isPresent() && Float.isFinite(hit.get().point().y())) {
            return hit.get().point().y();
        }
        return fallbackY;
    }

    private static final class FloatArrayBuilder {
        private float[] data;
        private int size;

        FloatArrayBuilder(int initialCapacity) {
            this.data = new float[Math.max(16, initialCapacity)];
        }

        void addSegment(
                float x0, float y0, float z0,
                float x1, float y1, float z1,
                float r, float g, float b, float a) {
            ensureCapacity(size + 14);
            data[size++] = x0;
            data[size++] = y0;
            data[size++] = z0;
            data[size++] = r;
            data[size++] = g;
            data[size++] = b;
            data[size++] = a;

            data[size++] = x1;
            data[size++] = y1;
            data[size++] = z1;
            data[size++] = r;
            data[size++] = g;
            data[size++] = b;
            data[size++] = a;
        }

        private void ensureCapacity(int minCapacity) {
            if (minCapacity <= data.length) {
                return;
            }
            int newCap = Math.max(minCapacity, data.length * 2);
            float[] next = new float[newCap];
            System.arraycopy(data, 0, next, 0, size);
            data = next;
        }

        float[] toArray() {
            float[] result = new float[size];
            System.arraycopy(data, 0, result, 0, size);
            return result;
        }
    }
}

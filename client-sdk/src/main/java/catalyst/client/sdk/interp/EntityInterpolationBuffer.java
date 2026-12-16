package catalyst.client.sdk.interp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Ring buffer and hermite/spherical interpolator for remote entity states.
 * Translates discrete 20 Hz (50ms interval) network tick deltas into smooth, jitter-free
 * 60+ FPS visual coordinates with interpolation delay buffering and dead-reckoning extrapolation.
 */
public class EntityInterpolationBuffer {

    public static final long DEFAULT_INTERPOLATION_DELAY_MS = 100L; // 2 server ticks buffer
    public static final long MAX_EXTRAPOLATION_MS = 250L;
    public static final float TELEPORT_THRESHOLD_SQ = 625.0f; // 25 meters snap threshold
    private static final int MAX_SNAPSHOTS = 40;

    private final List<InterpolationSnapshot> snapshots = new ArrayList<>();
    private final Object lock = new Object();

    public void pushSnapshot(InterpolationSnapshot snapshot) {
        synchronized (lock) {
            // Maintain chronological order
            if (snapshots.isEmpty()) {
                snapshots.add(snapshot);
                return;
            }

            InterpolationSnapshot last = snapshots.getLast();
            if (snapshot.timestampMs() >= last.timestampMs()) {
                snapshots.add(snapshot);
            } else {
                // Out-of-order packet insertion
                int idx = Collections.binarySearch(
                        snapshots,
                        snapshot,
                        (a, b) -> Long.compare(a.timestampMs(), b.timestampMs())
                );
                if (idx < 0) {
                    idx = -idx - 1;
                }
                snapshots.add(idx, snapshot);
            }

            // Prune old history
            while (snapshots.size() > MAX_SNAPSHOTS) {
                snapshots.removeFirst();
            }
        }
    }

    public InterpolatedEntityState sample(long currentClientTimeMs) {
        return sample(currentClientTimeMs, DEFAULT_INTERPOLATION_DELAY_MS);
    }

    private InterpolatedEntityState sample(long currentClientTimeMs, long interpolationDelayMs) {
        synchronized (lock) {
            if (snapshots.isEmpty()) {
                return new InterpolatedEntityState(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0, false);
            }
            if (snapshots.size() == 1) {
                return toStaticState(snapshots.getFirst());
            }

            long targetTimeMs = currentClientTimeMs - interpolationDelayMs;
            InterpolationSnapshot oldest = snapshots.getFirst();
            if (targetTimeMs <= oldest.timestampMs()) {
                return toStaticState(oldest);
            }

            InterpolationSnapshot newest = snapshots.getLast();
            if (targetTimeMs > newest.timestampMs()) {
                return extrapolate(newest, targetTimeMs);
            }

            return interpolateBracket(oldest, newest, targetTimeMs);
        }
    }

    private static InterpolatedEntityState toStaticState(InterpolationSnapshot s) {
        return new InterpolatedEntityState(
                s.x(), s.y(), s.z(),
                s.vx(), s.vy(), s.vz(),
                s.yaw(), s.pitch(),
                s.moveFlags(),
                false
        );
    }

    private static InterpolatedEntityState extrapolate(InterpolationSnapshot newest, long targetTimeMs) {
        long deltaAheadMs = Math.min(targetTimeMs - newest.timestampMs(), MAX_EXTRAPOLATION_MS);
        float dtSec = (float) deltaAheadMs / 1000.0f;
        float ratio = (float) deltaAheadMs / (float) MAX_EXTRAPOLATION_MS;
        float decay = Math.max(0.0f, 1.0f - ratio);
        float effectiveDt = dtSec * (1.0f - 0.5f * ratio);

        return new InterpolatedEntityState(
                newest.x() + (newest.vx() * effectiveDt),
                newest.y() + (newest.vy() * effectiveDt),
                newest.z() + (newest.vz() * effectiveDt),
                newest.vx() * decay,
                newest.vy() * decay,
                newest.vz() * decay,
                newest.yaw(),
                Math.clamp(newest.pitch(), -90.0f, 90.0f),
                newest.moveFlags(),
                true
        );
    }

    private InterpolatedEntityState interpolateBracket(
            InterpolationSnapshot oldest, InterpolationSnapshot newest, long targetTimeMs) {
        InterpolationSnapshot s0 = oldest;
        InterpolationSnapshot s1 = newest;
        for (int i = 0; i < snapshots.size() - 1; i++) {
            InterpolationSnapshot cur = snapshots.get(i);
            InterpolationSnapshot nxt = snapshots.get(i + 1);
            if (cur.timestampMs() <= targetTimeMs && targetTimeMs <= nxt.timestampMs()) {
                s0 = cur;
                s1 = nxt;
                break;
            }
        }

        float dx = s1.x() - s0.x();
        float dy = s1.y() - s0.y();
        float dz = s1.z() - s0.z();
        if (dx * dx + dy * dy + dz * dz > TELEPORT_THRESHOLD_SQ) {
            return toStaticState(s1);
        }

        long spanMs = s1.timestampMs() - s0.timestampMs();
        float alpha = (spanMs > 0) ? Math.clamp((float) (targetTimeMs - s0.timestampMs()) / (float) spanMs, 0.0f, 1.0f) : 0.0f;
        return new InterpolatedEntityState(
                s0.x() + alpha * dx,
                s0.y() + alpha * dy,
                s0.z() + alpha * dz,
                s0.vx() + alpha * (s1.vx() - s0.vx()),
                s0.vy() + alpha * (s1.vy() - s0.vy()),
                s0.vz() + alpha * (s1.vz() - s0.vz()),
                interpolateAngleDegrees(s0.yaw(), s1.yaw(), alpha),
                interpolatePitchDegrees(s0.pitch(), s1.pitch(), alpha),
                s1.moveFlags(),
                false
        );
    }

    private static float interpolateAngleDegrees(float a0, float a1, float alpha) {
        float diff = (a1 - a0) % 360.0f;
        if (diff > 180.0f) {
            diff -= 360.0f;
        } else if (diff < -180.0f) {
            diff += 360.0f;
        }
        float res = a0 + alpha * diff;
        return (res % 360.0f + 360.0f) % 360.0f;
    }

    private static float interpolatePitchDegrees(float p0, float p1, float alpha) {
        float c0 = Math.clamp(p0, -90.0f, 90.0f);
        float c1 = Math.clamp(p1, -90.0f, 90.0f);
        return Math.clamp(c0 + alpha * (c1 - c0), -90.0f, 90.0f);
    }

    public int getSnapshotCount() {
        synchronized (lock) {
            return snapshots.size();
        }
    }

    public void clear() {
        synchronized (lock) {
            snapshots.clear();
        }
    }
}

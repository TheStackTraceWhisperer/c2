package com.example.client.desktop.input;

import com.example.asset.collision.SweepMoveResult;
import com.example.asset.collision.VerticalBodyState;
import com.example.asset.geometry.Vector3f;
import com.ffxi.viewer.collision.ZoneCollisionSystem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * Bounded ring buffer of recent predicted movement frames for deterministic
 * server-reconciliation rewind and replay.
 */
public final class ClientPredictionBuffer {

    public static final int DEFAULT_CAPACITY = 128;
    public static final int MAX_REPLAY_STEPS = 8;
    private static final float MAX_COALESCED_DT = 0.05f;
    private static final float VEL_MATCH_EPS = 1.0e-3f;

    public record PredictedFrame(
            long clientTick,
            float vx,
            float vz,
            boolean jumpTriggered,
            float dt,
            float simX,
            float simY,
            float simZ,
            VerticalBodyState bodyState
    ) {
    }

    public record ReplayResult(
            float simX,
            float simY,
            float simZ,
            VerticalBodyState bodyState,
            int replayedFrames
    ) {
    }

    private final int capacity;
    private final Deque<PredictedFrame> frames;

    public ClientPredictionBuffer() {
        this(DEFAULT_CAPACITY);
    }

    public ClientPredictionBuffer(int capacity) {
        this.capacity = Math.max(1, capacity);
        this.frames = new ArrayDeque<>(this.capacity);
    }

    public void push(PredictedFrame frame) {
        if (frame == null) {
            return;
        }
        while (frames.size() >= capacity) {
            frames.removeFirst();
        }
        frames.addLast(frame);
    }

    public void discardUpTo(long serverAckTick) {
        while (!frames.isEmpty() && frames.peekFirst().clientTick() <= serverAckTick) {
            frames.removeFirst();
        }
    }

    public Optional<PredictedFrame> findLatestFrameForTick(long clientTick) {
        PredictedFrame match = null;
        for (PredictedFrame frame : frames) {
            if (frame.clientTick() == clientTick) {
                match = frame;
            }
        }
        return Optional.ofNullable(match);
    }

    public List<PredictedFrame> framesAfter(long serverAckTick) {
        List<PredictedFrame> unacked = new ArrayList<>();
        for (PredictedFrame frame : frames) {
            if (frame.clientTick() > serverAckTick) {
                unacked.add(frame);
            }
        }
        return unacked;
    }

    public void clear() {
        frames.clear();
    }

    public int size() {
        return frames.size();
    }

    /**
     * Rewinds to the authoritative server position/state at {@code serverAckTick}, discards acknowledged
     * frames, and replays all unacknowledged frames deterministically.
     */
    public ReplayResult replayFrom(
            float serverX,
            float serverY,
            float serverZ,
            VerticalBodyState serverBodyState,
            long serverAckTick,
            ZoneCollisionSystem collisionSystem,
            float jumpImpulse
    ) {
        discardUpTo(serverAckTick);
        List<PredictedFrame> pending = framesAfter(serverAckTick);
        List<PredictedFrame> steps = coalesceAndCap(pending);
        float x = serverX;
        float y = serverY;
        float z = serverZ;
        VerticalBodyState state = serverBodyState != null ? serverBodyState : VerticalBodyState.INITIAL;

        for (PredictedFrame frame : steps) {
            float targetX = x + frame.vx() * frame.dt();
            float targetZ = z + frame.vz() * frame.dt();
            if (collisionSystem != null) {
                float impulse = frame.jumpTriggered() && state.grounded() ? Math.abs(jumpImpulse) : 0.0f;
                SweepMoveResult step = collisionSystem.sweepMove(
                        new Vector3f(x, y, z),
                        new Vector3f(targetX, y, targetZ),
                        frame.dt(),
                        state,
                        impulse
                );
                x = step.position().x();
                y = step.position().y();
                z = step.position().z();
                state = step.bodyState();
            } else {
                x = targetX;
                z = targetZ;
            }
        }
        return new ReplayResult(x, y, z, state, pending.size());
    }

    private static List<PredictedFrame> coalesceAndCap(List<PredictedFrame> pending) {
        List<PredictedFrame> merged = new ArrayList<>(Math.min(pending.size(), MAX_REPLAY_STEPS * 2));
        for (PredictedFrame frame : pending) {
            float dt = (Float.isFinite(frame.dt()) && frame.dt() > 0.0f)
                    ? Math.min(frame.dt(), MovementInputHandler.MAX_STEP_DT)
                    : 0.0f;
            if (dt <= 0.0f) {
                continue;
            }
            if (!merged.isEmpty() && canMerge(merged.getLast(), frame, dt)) {
                PredictedFrame prev = merged.getLast();
                merged.set(merged.size() - 1, new PredictedFrame(
                        frame.clientTick(), frame.vx(), frame.vz(), false,
                        prev.dt() + dt, frame.simX(), frame.simY(), frame.simZ(), frame.bodyState()
                ));
            } else {
                merged.add(new PredictedFrame(
                        frame.clientTick(), frame.vx(), frame.vz(), frame.jumpTriggered(),
                        dt, frame.simX(), frame.simY(), frame.simZ(), frame.bodyState()
                ));
            }
        }
        if (merged.size() > MAX_REPLAY_STEPS) {
            return merged.subList(merged.size() - MAX_REPLAY_STEPS, merged.size());
        }
        return merged;
    }

    private static boolean canMerge(PredictedFrame prev, PredictedFrame next, float clampedDt) {
        return !prev.jumpTriggered()
                && !next.jumpTriggered()
                && Math.abs(prev.vx() - next.vx()) <= VEL_MATCH_EPS
                && Math.abs(prev.vz() - next.vz()) <= VEL_MATCH_EPS
                && (prev.dt() + clampedDt) <= MAX_COALESCED_DT;
    }
}

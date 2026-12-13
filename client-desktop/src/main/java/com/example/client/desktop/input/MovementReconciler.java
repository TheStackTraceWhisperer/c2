package com.example.client.desktop.input;

import com.example.asset.collision.VerticalBodyState;
import com.ffxi.viewer.collision.ZoneCollisionSystem;

import java.util.Optional;

/**
 * Package-private reconciliation decision helper matching authoritative server ACKs
 * against the historical prediction frame at {@code serverAckTick} before discarding ACKs.
 */
final class MovementReconciler {

    enum Action {
        NONE,
        SET_POSITION,
        APPLY_DELTA
    }

    record Outcome(
            Action action,
            float targetX,
            float targetY,
            float targetZ,
            VerticalBodyState targetBody,
            boolean replayed
    ) {
        static Outcome none() {
            return new Outcome(Action.NONE, 0.0f, 0.0f, 0.0f, null, false);
        }

        static Outcome setPosition(float x, float y, float z) {
            return new Outcome(Action.SET_POSITION, x, y, z, null, false);
        }

        static Outcome applyDelta(float x, float y, float z, VerticalBodyState body, boolean replayed) {
            return new Outcome(Action.APPLY_DELTA, x, y, z, body, replayed);
        }
    }

    private MovementReconciler() {
    }

    static Outcome resolve(
            float serverX,
            float serverY,
            float serverZ,
            boolean serverReconciled,
            long serverAckTick,
            ZoneCollisionSystem collisionSystem,
            MovementPhysicsStepper stepper,
            ClientPredictionBuffer predictionBuffer
    ) {
        if (serverAckTick < 0L) {
            return Outcome.applyDelta(serverX, serverY, serverZ, stepper.getBodyState(), false);
        }
        Optional<ClientPredictionBuffer.PredictedFrame> ackedOpt =
                predictionBuffer.findLatestFrameForTick(serverAckTick);
        predictionBuffer.discardUpTo(serverAckTick);

        float rawDist = dist3(
                serverX, serverY, serverZ,
                stepper.getSimX(), stepper.getSimY(), stepper.getSimZ()
        );
        if (rawDist > MovementInputHandler.HARD_SNAP_DISTANCE) {
            predictionBuffer.clear();
            return Outcome.setPosition(serverX, serverY, serverZ);
        }

        if (!serverReconciled) {
            return resolveAcceptedAck(
                    serverX, serverY, serverZ, serverAckTick, collisionSystem,
                    stepper, predictionBuffer, ackedOpt.orElse(null)
            );
        }
        return resolveAuthoritativeReconcile(
                serverX, serverY, serverZ, rawDist, serverAckTick, collisionSystem,
                stepper, predictionBuffer, ackedOpt.orElse(null)
        );
    }

    private static Outcome resolveAcceptedAck(
            float serverX,
            float serverY,
            float serverZ,
            long serverAckTick,
            ZoneCollisionSystem collisionSystem,
            MovementPhysicsStepper stepper,
            ClientPredictionBuffer predictionBuffer,
            ClientPredictionBuffer.PredictedFrame acked
    ) {
        if (acked == null) {
            if (predictionBuffer.size() > 0) {
                return Outcome.none();
            }
            return Outcome.applyDelta(serverX, serverY, serverZ, stepper.getBodyState(), false);
        }

        float histDist = dist3(serverX, serverY, serverZ, acked.simX(), acked.simY(), acked.simZ());
        if (histDist <= MovementInputHandler.DRIFT_TOLERANCE) {
            return Outcome.none();
        }
        if (histDist > MovementInputHandler.REPLAY_SKIP_DISTANCE) {
            predictionBuffer.clear();
            return Outcome.applyDelta(serverX, serverY, serverZ, acked.bodyState(), false);
        }
        return replayPendingOrDirect(
                serverX, serverY, serverZ, acked.bodyState(), serverAckTick, collisionSystem, predictionBuffer
        );
    }

    private static Outcome resolveAuthoritativeReconcile(
            float serverX,
            float serverY,
            float serverZ,
            float rawDist,
            long serverAckTick,
            ZoneCollisionSystem collisionSystem,
            MovementPhysicsStepper stepper,
            ClientPredictionBuffer predictionBuffer,
            ClientPredictionBuffer.PredictedFrame acked
    ) {
        if (rawDist > MovementInputHandler.REPLAY_SKIP_DISTANCE) {
            predictionBuffer.clear();
            return Outcome.applyDelta(serverX, serverY, serverZ, stepper.getBodyState(), false);
        }
        if (predictionBuffer.size() > 0) {
            VerticalBodyState rewindBody = acked != null
                    ? acked.bodyState()
                    : new VerticalBodyState(0.0f, stepper.isGrounded(), stepper.getBodyState().floorNormal(), false);
            var replay = predictionBuffer.replayFrom(
                    serverX, serverY, serverZ, rewindBody, serverAckTick,
                    collisionSystem, MovementInputHandler.JUMP_IMPULSE
            );
            return Outcome.applyDelta(replay.simX(), replay.simY(), replay.simZ(), replay.bodyState(), true);
        }
        return Outcome.applyDelta(serverX, serverY, serverZ, stepper.getBodyState(), false);
    }

    private static Outcome replayPendingOrDirect(
            float serverX,
            float serverY,
            float serverZ,
            VerticalBodyState baseBody,
            long serverAckTick,
            ZoneCollisionSystem collisionSystem,
            ClientPredictionBuffer predictionBuffer
    ) {
        if (predictionBuffer.size() <= 0) {
            return Outcome.applyDelta(serverX, serverY, serverZ, baseBody, false);
        }
        var replay = predictionBuffer.replayFrom(
                serverX, serverY, serverZ, baseBody, serverAckTick,
                collisionSystem, MovementInputHandler.JUMP_IMPULSE
        );
        return Outcome.applyDelta(replay.simX(), replay.simY(), replay.simZ(), replay.bodyState(), true);
    }

    private static float dist3(float x0, float y0, float z0, float x1, float y1, float z1) {
        float dx = x0 - x1;
        float dy = y0 - y1;
        float dz = z0 - z1;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}

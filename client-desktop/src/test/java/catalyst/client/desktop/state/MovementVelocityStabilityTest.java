package catalyst.client.desktop.state;

import catalyst.client.sdk.prediction.MovementController;
import catalyst.client.sdk.prediction.MovementInput;

import catalyst.sim.geometry.Vector3f;
import catalyst.client.engine.scene.LocalActorVisualSmoother;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovementVelocityStabilityTest {

    private record NetPkt(long deliverAtMs, float x, float y, float z, long clientTick, boolean reconciled) {
    }

    private record VelocityStats(float avg, float min, float max, float spread, float finalDrawZ) {
    }

    @Test
    void steadyForwardRunMaintainsConstantPerceivedVelocityAcrossRttsAndFrameRates() {
        int[] rttsMs = {2, 20, 60, 120};
        int[] fpsRates = {144, 60};
        for (int fps : fpsRates) {
            for (int rttMs : rttsMs) {
                VelocityStats stats = simulateForwardRun(fps, rttMs);
                float expected = MovementController.MOVE_SPEED;
                assertTrue(stats.min() >= expected - 0.05f,
                        String.format("fps=%d rtt=%dms min=%.3f", fps, rttMs, stats.min()));
                assertTrue(stats.max() <= expected + 0.05f,
                        String.format("fps=%d rtt=%dms max=%.3f", fps, rttMs, stats.max()));
                assertTrue(stats.spread() <= 0.05f,
                        String.format("fps=%d rtt=%dms spread=%.3f", fps, rttMs, stats.spread()));
                assertEquals(expected, stats.avg(), 0.02f,
                        String.format("fps=%d rtt=%dms avg=%.3f", fps, rttMs, stats.avg()));
            }
        }
    }

    @Test
    void hardStopWithDelayedInFlightServerAcksHasZeroSlideOrPullback() {
        MovementController handler = new MovementController();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
        LocalActorVisualSmoother smoother = new LocalActorVisualSmoother();
        smoother.snap(0.0f, 0.0f, 0.0f, 0.0f);
        float dt = 1.0f / 144.0f;
        Queue<NetPkt> toServer = new ArrayDeque<>();
        Queue<NetPkt> toClient = new ArrayDeque<>();
        long[] nextServerTickMs = {20L};

        float stopZ = 0.0f;
        for (int f = 0; f < 220; f++) {
            long nowMs = Math.round(f * dt * 1000.0);
            pumpServerLoop(nowMs, 40, nextServerTickMs, toServer, toClient, handler);
            boolean forward = f < 144;
            MovementInput input = new MovementInput(forward ? 1.0f : 0.0f, 0.0f, false, false, false, false);
            var res = handler.compute(input, false, false, 0.0f, 0.0f, 0.0f, dt, nowMs, null);
            enqueueIfSent(nowMs, 40, res, handler, toServer);
            smoother.update(dt, res.x(), res.y(), res.z(), res.yaw(), Vector3f.UP, true);
            if (f == 144) {
                stopZ = smoother.getDrawZ();
            } else if (f > 144) {
                assertEquals(stopZ, smoother.getDrawZ(), 1e-4f,
                        "Character must remain locked in place at frame " + f);
            }
        }
        assertTrue(stopZ > 5.0f);
    }

    @Test
    void serverClampReplaysUnackedFramesInsteadOfRewindingByRtt() {
        MovementController handler = new MovementController();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
        float dt = 1.0f / 144.0f;
        MovementInput forwardInput = new MovementInput(1.0f, 0.0f, false, false, false, false);

        float zAtTick2 = 0.0f;
        long targetTick = 2L;
        for (int f = 0; f < 24; f++) {
            long nowMs = Math.round(f * dt * 1000.0);
            var res = handler.compute(forwardInput, false, false, 0.0f, 0.0f, 0.0f, dt, nowMs, null);
            if (res.shouldSendPacket() && handler.getClientTickCounter() == targetTick) {
                zAtTick2 = res.simZ();
            }
        }

        float preReconcileSimZ = handler.getSimZ();
        float deltaSinceTick2 = preReconcileSimZ - zAtTick2;
        assertTrue(deltaSinceTick2 > 0.25f);

        handler.reconcile(0.0f, 0.0f, zAtTick2 - 0.25f, true, targetTick, null);
        assertEquals(preReconcileSimZ - 0.25f, handler.getSimZ(), 0.02f);
    }

    private static VelocityStats simulateForwardRun(int fps, int rttMs) {
        MovementController handler = new MovementController();
        handler.resetForZoneTransition(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
        LocalActorVisualSmoother smoother = new LocalActorVisualSmoother();
        smoother.snap(0.0f, 0.0f, 0.0f, 0.0f);

        float dt = 1.0f / fps;
        int totalFrames = fps * 3;
        Queue<NetPkt> toServer = new ArrayDeque<>();
        Queue<NetPkt> toClient = new ArrayDeque<>();
        long[] nextServerTickMs = {20L};
        MovementInput forward = new MovementInput(1.0f, 0.0f, false, false, false, false);

        float prevDrawZ = 0.0f;
        float minV = Float.POSITIVE_INFINITY;
        float maxV = Float.NEGATIVE_INFINITY;
        double sumV = 0.0;
        int count = 0;
        int warmupFrames = fps / 5;

        for (int f = 0; f < totalFrames; f++) {
            long nowMs = Math.round(f * dt * 1000.0);
            pumpServerLoop(nowMs, rttMs, nextServerTickMs, toServer, toClient, handler);
            var res = handler.compute(forward, false, false, 0.0f, 0.0f, 0.0f, dt, nowMs, null);
            enqueueIfSent(nowMs, rttMs, res, handler, toServer);
            smoother.update(dt, res.x(), res.y(), res.z(), res.yaw(), Vector3f.UP, true);

            float drawZ = smoother.getDrawZ();
            if (f > warmupFrames) {
                float vel = (drawZ - prevDrawZ) / dt;
                minV = Math.min(minV, vel);
                maxV = Math.max(maxV, vel);
                sumV += vel;
                count++;
            }
            prevDrawZ = drawZ;
        }
        return new VelocityStats((float) (sumV / count), minV, maxV, maxV - minV, prevDrawZ);
    }

    private static void pumpServerLoop(
            long nowMs,
            int rttMs,
            long[] nextServerTickMs,
            Queue<NetPkt> toServer,
            Queue<NetPkt> toClient,
            MovementController handler
    ) {
        int halfRtt = Math.max(1, rttMs / 2);
        while (nextServerTickMs[0] <= nowMs) {
            while (!toServer.isEmpty() && toServer.peek().deliverAtMs() <= nextServerTickMs[0]) {
                NetPkt p = toServer.poll();
                toClient.add(new NetPkt(nextServerTickMs[0] + halfRtt, p.x(), p.y(), p.z(), p.clientTick(), false));
            }
            nextServerTickMs[0] += 50L;
        }
        NetPkt latest = null;
        while (!toClient.isEmpty() && toClient.peek().deliverAtMs() <= nowMs) {
            latest = toClient.poll();
        }
        if (latest != null) {
            handler.reconcile(latest.x(), latest.y(), latest.z(), latest.reconciled(), latest.clientTick(), null);
        }
    }

    private static void enqueueIfSent(
            long nowMs,
            int rttMs,
            MovementController.MovementResult res,
            MovementController handler,
            Queue<NetPkt> toServer
    ) {
        if (res.shouldSendPacket()) {
            toServer.add(new NetPkt(
                    nowMs + Math.max(1, rttMs / 2),
                    res.simX(), res.simY(), res.simZ(),
                    handler.getClientTickCounter(), false
            ));
        }
    }
}

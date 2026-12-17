package catalyst.client.sdk.session;

import catalyst.protocol.system.PongMessage;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class ClientKeepAlive {

    private final ClientSession session;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "client-sdk-keepalive");
        t.setDaemon(true);
        return t;
    });

    private volatile ScheduledFuture<?> task;

    @Getter private volatile String status = "idle";
    @Getter private volatile long lastRttMs = -1;

    private volatile String sessionId;
    private volatile long lastPingSentTimeMs;
    private volatile boolean steppedMode;
    private volatile long stepIntervalMs;
    private volatile long nextPingAtMs;

    public synchronized void start(String sessionId, long intervalMs) {
        if (isActive()) {
            log.warn("ClientKeepAlive already active for session={}, ignoring duplicate start", this.sessionId);
            return;
        }
        this.steppedMode = false;
        this.sessionId = sessionId;
        this.status = "connected";
        long interval = Math.max(250L, intervalMs);

        this.task = scheduler.scheduleWithFixedDelay(this::runPingTick, 0L, interval, TimeUnit.MILLISECONDS);
        log.info("ClientKeepAlive started session={} interval={}ms", sessionId, interval);
    }

    /** Starts deterministic caller-driven keepalive without spawning a background scheduler task. */
    public synchronized void startStepped(String sessionId, long intervalMs, long nowMs) {
        if (isActive()) {
            log.warn("ClientKeepAlive already active for session={}, ignoring duplicate start", this.sessionId);
            return;
        }
        this.steppedMode = true;
        this.sessionId = sessionId;
        this.status = "connected";
        this.stepIntervalMs = Math.max(250L, intervalMs);
        this.nextPingAtMs = nowMs;
    }

    public synchronized void step(long nowMs) {
        if (!steppedMode || "idle".equals(status) || nowMs < nextPingAtMs) {
            return;
        }
        sendPingAt(nowMs);
        nextPingAtMs = nowMs + stepIntervalMs;
    }

    private synchronized void runPingTick() {
        if (task == null || task.isCancelled() || task.isDone()) {
            return;
        }
        sendPing();
    }

    public synchronized void stop() {
        ScheduledFuture<?> current = this.task;
        this.task = null;
        this.steppedMode = false;
        if (current != null) {
            current.cancel(true);
        }
        status = "idle";
        log.info("ClientKeepAlive stopped");
    }

    @PreDestroy
    public void shutdown() {
        stop();
        scheduler.shutdownNow();
    }

    public void sendPing() {
        sendPingAt(System.currentTimeMillis());
    }

    private void sendPingAt(long timestampMs) {
        lastPingSentTimeMs = timestampMs;
        try {
            session.sendPing(lastPingSentTimeMs, "ping-" + sessionId);
            session.maybeRefreshToken(timestampMs);
        } catch (Exception e) {
            status = "failed";
            log.warn("PING_ERR: {}", e.getMessage());
        }
    }

    public void handlePong(PongMessage resp) {
        handlePong(resp, System.currentTimeMillis());
    }

    public void handlePong(PongMessage resp, long nowMs) {
        long rtt = lastPingSentTimeMs > 0
                ? Math.max(0, nowMs - lastPingSentTimeMs)
                : Math.max(0, nowMs - resp.timestamp());
        status = "ok";
        lastRttMs = rtt;
        log.info("PONG session={} rtt={}ms", sessionId, rtt);
    }

    private boolean isActive() {
        ScheduledFuture<?> current = this.task;
        return (current != null && !current.isCancelled() && !current.isDone())
                || (steppedMode && !"idle".equals(status));
    }
}

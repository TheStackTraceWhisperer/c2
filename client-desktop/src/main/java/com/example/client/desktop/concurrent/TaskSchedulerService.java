package com.example.client.desktop.concurrent;

import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

@Slf4j
@Singleton
public class TaskSchedulerService implements TaskScheduler {

    public static final int MAX_FOREGROUND_TASKS_PER_FRAME = 256;

    private final Queue<Runnable> foregroundQueue = new ConcurrentLinkedQueue<>();

    @Override
    public void runOnMainThread(Runnable action) {
        if (action == null) return;
        foregroundQueue.add(action);
    }

    @Override
    public void processForegroundTasks() {
        int processed = 0;
        Runnable task;
        while (processed < MAX_FOREGROUND_TASKS_PER_FRAME && (task = foregroundQueue.poll()) != null) {
            processed++;
            try {
                task.run();
            } catch (Throwable t) {
                log.error("[TaskScheduler] Error executing foreground task: {}", t.getMessage(), t);
            }
        }
    }
}

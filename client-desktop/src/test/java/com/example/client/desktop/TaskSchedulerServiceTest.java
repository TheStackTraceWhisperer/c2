package com.example.client.desktop;

import com.example.client.desktop.concurrent.TaskSchedulerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskSchedulerServiceTest {

    private TaskSchedulerService scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new TaskSchedulerService();
    }

    @Test
    void testForegroundTaskExecution() {
        AtomicBoolean ran = new AtomicBoolean(false);
        scheduler.runOnMainThread(() -> ran.set(true));

        assertFalse(ran.get(), "Should not run before processForegroundTasks");
        scheduler.processForegroundTasks();
        assertTrue(ran.get(), "Should have run after processForegroundTasks");
    }

    @Test
    void testForegroundTaskDrainBoundedPerFrame() {
        AtomicInteger count = new AtomicInteger(0);
        int total = TaskSchedulerService.MAX_FOREGROUND_TASKS_PER_FRAME + 44;
        for (int i = 0; i < total; i++) {
            scheduler.runOnMainThread(count::incrementAndGet);
        }

        scheduler.processForegroundTasks();
        assertEquals(TaskSchedulerService.MAX_FOREGROUND_TASKS_PER_FRAME, count.get());

        scheduler.processForegroundTasks();
        assertEquals(total, count.get());
    }

    @Test
    void testForegroundTaskExceptionDoesNotBlockSubsequentTasks() {
        AtomicBoolean ranAfterFailure = new AtomicBoolean(false);
        scheduler.runOnMainThread(null);
        scheduler.runOnMainThread(() -> {
            throw new IllegalStateException("boom");
        });
        scheduler.runOnMainThread(() -> ranAfterFailure.set(true));

        assertDoesNotThrow(scheduler::processForegroundTasks);
        assertTrue(ranAfterFailure.get());
    }
}

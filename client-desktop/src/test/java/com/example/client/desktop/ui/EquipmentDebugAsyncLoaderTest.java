package com.example.client.desktop.ui;

import com.example.client.desktop.concurrent.TaskSchedulerService;
import com.example.zone.dto.ActorAppearance;
import com.ffxi.tables.RaceGenderConfig;
import com.ffxi.viewer.CharacterAssetCache;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentDebugAsyncLoaderTest {

    private static final class CapturingExecutor extends AbstractExecutorService {
        final List<Runnable> submitted = new ArrayList<>();
        boolean shutdown = false;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return List.copyOf(submitted);
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }

        @Override
        public void execute(Runnable command) {
            submitted.add(command);
        }
    }

    @Test
    @DisplayName("Stale generation index requests are discarded without invoking main-thread callbacks")
    void testStaleGenerationGuard() {
        TaskSchedulerService scheduler = new TaskSchedulerService();
        CapturingExecutor executor = new CapturingExecutor();
        try (EquipmentDebugAsyncLoader loader = new EquipmentDebugAsyncLoader(scheduler, executor)) {
            AtomicInteger successCount = new AtomicInteger();
            AtomicInteger errorCount = new AtomicInteger();

            assertTrue(loader.requestSlotIndex(
                    Path.of("/nonexistent-1"),
                    RaceGenderConfig.HumeM,
                    map -> successCount.incrementAndGet(),
                    err -> errorCount.incrementAndGet()
            ));
            long firstGen = loader.currentIndexGen();

            // Second request supersedes the first
            assertTrue(loader.requestSlotIndex(
                    Path.of("/nonexistent-2"),
                    RaceGenderConfig.ElvaanM,
                    map -> successCount.incrementAndGet(),
                    err -> errorCount.incrementAndGet()
            ));
            assertEquals(firstGen + 1, loader.currentIndexGen());
            assertEquals(2, executor.submitted.size());

            // Run the superseded first task; it must exit without queueing a main-thread callback
            executor.submitted.get(0).run();
            scheduler.processForegroundTasks();
            assertEquals(0, successCount.get());
            assertEquals(0, errorCount.get());
        }
        assertTrue(executor.isShutdown());
    }

    @Test
    @DisplayName("dispose is idempotent, invalidates generations, and rejects subsequent requests")
    void testDisposeAndValidation() {
        TaskSchedulerService scheduler = new TaskSchedulerService();
        CapturingExecutor executor = new CapturingExecutor();
        EquipmentDebugAsyncLoader loader = new EquipmentDebugAsyncLoader(scheduler, executor);

        try (CharacterAssetCache cache = new CharacterAssetCache()) {
            assertFalse(loader.requestSwap(null, cache, ActorAppearance.forPlayer(1, 0, 1), 0, null, null));
            assertFalse(loader.requestRaceEmotes(Path.of("/nonexistent"), cache, RaceGenderConfig.Chocobo, null, null));

            assertTrue(loader.dispose());
            assertFalse(loader.dispose(), "Second dispose must return false");
            assertTrue(loader.isDisposed());

            AtomicBoolean called = new AtomicBoolean(false);
            assertFalse(loader.requestSwap(
                    Path.of("/nonexistent"),
                    cache,
                    ActorAppearance.forPlayer(1, 0, 1),
                    0,
                    (inst, race) -> called.set(true),
                    err -> called.set(true)
            ));
            assertFalse(loader.requestSlotIndex(
                    Path.of("/nonexistent"),
                    RaceGenderConfig.HumeM,
                    map -> called.set(true),
                    err -> called.set(true)
            ));
            assertFalse(loader.requestRaceEmotes(
                    Path.of("/nonexistent"),
                    cache,
                    RaceGenderConfig.HumeM,
                    emotes -> called.set(true),
                    err -> called.set(true)
            ));
            scheduler.processForegroundTasks();
            assertFalse(called.get());
        }
    }
}

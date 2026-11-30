package com.example.client.desktop.engine;

import com.example.client.desktop.concurrent.TaskSchedulerService;
import com.example.client.desktop.engine.services.state.ApplicationStateService;
import com.example.client.desktop.engine.services.time.FrameTimeService;
import com.example.client.desktop.engine.services.window.WindowService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngineTest {

    private static Engine createEngine(List<IService> services) {
        return new Engine(
                (frames, handle) -> false,
                new ApplicationStateService(() -> null),
                services,
                new WindowService(null),
                new FrameTimeService(),
                new TaskSchedulerService()
        );
    }

    private static final class RecordingService implements IService {
        private final String name;
        private final int order;
        private final List<String> log;
        private final RuntimeException startFailure;
        private final RuntimeException stopFailure;

        RecordingService(
                String name,
                int order,
                List<String> log,
                RuntimeException startFailure,
                RuntimeException stopFailure
        ) {
            this.name = name;
            this.order = order;
            this.log = log;
            this.startFailure = startFailure;
            this.stopFailure = stopFailure;
        }

        @Override
        public int executionOrder() {
            return order;
        }

        @Override
        public void start() {
            log.add("start:" + name);
            if (startFailure != null) {
                throw startFailure;
            }
        }

        @Override
        public void stop() {
            log.add("stop:" + name);
            if (stopFailure != null) {
                throw stopFailure;
            }
        }
    }

    @Test
    @DisplayName("shutdown only stops started services when init fails partway")
    void testShutdownOnlyStopsStartedServices() {
        List<String> events = new ArrayList<>();
        IService started = new RecordingService("first", 1, events, null, null);
        IService failingStart = new RecordingService(
                "second", 2, events, new IllegalStateException("start failed"), null
        );
        IService unstarted = new RecordingService("third", 3, events, null, null);

        Engine engine = createEngine(List.of(unstarted, failingStart, started));

        assertThrows(IllegalStateException.class, engine::run);

        assertEquals(List.of("start:first", "start:second", "stop:first"), events);
    }

    @Test
    @DisplayName("shutdown catches stop exceptions and continues stopping remaining services in reverse order")
    void testShutdownCatchesExceptionsAndContinuesInReverseOrder() {
        List<String> events = new ArrayList<>();
        IService first = new RecordingService("first", 1, events, null, null);
        IService second = new RecordingService(
                "second", 2, events, null, new RuntimeException("stop failure")
        );
        IService third = new RecordingService("third", 3, events, null, null);

        Engine engine = createEngine(List.of(third, first, second));

        engine.init();
        assertDoesNotThrow(engine::shutdown);

        assertEquals(
                List.of("start:first", "start:second", "start:third", "stop:third", "stop:second", "stop:first"),
                events
        );
    }
}

package catalyst.client.engine.imgui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ImGuiRegistryTest {

    @Test
    @DisplayName("Mounts only GLOBAL beans from DI, honors order/visibility, and manages state-scoped handles")
    void testHybridGlobalAndScopedLifecycle() throws Exception {
        List<String> rendered = new ArrayList<>();

        ImGuiComponent globalLate = component(20, ImGuiScope.GLOBAL, true, () -> rendered.add("global-20"));
        ImGuiComponent nonGlobalBean = component(5, ImGuiScope.STATE_SCOPED, true, () -> rendered.add("not-auto"));
        ImGuiRegistry registry = new ImGuiRegistry(List.of(globalLate, nonGlobalBean));

        ImGuiComponent hiddenScoped = component(1, ImGuiScope.STATE_SCOPED, false, () -> rendered.add("hidden"));
        ImGuiComponent activeScoped = component(10, ImGuiScope.STATE_SCOPED, true, () -> rendered.add("scoped-10"));

        registry.register(hiddenScoped);
        try (AutoCloseable handle = registry.register(activeScoped)) {
            registry.renderAll();
            assertEquals(List.of("scoped-10", "global-20"), rendered);
        }

        rendered.clear();
        registry.renderAll();
        assertEquals(List.of("global-20"), rendered);

        registry.clearScoped();
        rendered.clear();
        registry.renderAll();
        assertEquals(List.of("global-20"), rendered);
    }

    @Test
    @DisplayName("Isolates exceptions from a failing component so later components still render")
    void testExceptionIsolation() {
        List<String> rendered = new ArrayList<>();
        ImGuiRegistry registry = new ImGuiRegistry();
        registry.register(component(1, ImGuiScope.STATE_SCOPED, true, () -> {
            throw new IllegalStateException("boom");
        }));
        registry.register(component(2, ImGuiScope.STATE_SCOPED, true, () -> rendered.add("healthy")));

        registry.renderAll();
        assertEquals(List.of("healthy"), rendered);
    }

    private static ImGuiComponent component(
            int order,
            ImGuiScope scope,
            boolean visible,
            Runnable action
    ) {
        AtomicBoolean vis = new AtomicBoolean(visible);
        return new ImGuiComponent() {
            @Override
            public void render() {
                action.run();
            }

            @Override
            public boolean isVisible() {
                return vis.get();
            }

            @Override
            public int order() {
                return order;
            }

            @Override
            public ImGuiScope scope() {
                return scope;
            }
        };
    }
}

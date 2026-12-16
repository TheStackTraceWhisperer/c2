package catalyst.client.engine.imgui;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Hybrid overlay registry for {@link ImGuiService}.
 *
 * <p>Micronaut beans declaring {@link ImGuiScope#GLOBAL} are mounted automatically at startup,
 * while transient overlays are attached and removed explicitly per active {@code ApplicationState}
 * via {@link #register(ImGuiComponent)}.
 */
@Slf4j
@Singleton
public final class ImGuiRegistry {

    private static final Comparator<ImGuiComponent> RENDER_ORDER =
            Comparator.comparingInt(ImGuiComponent::order);

    private final List<ImGuiComponent> globalComponents = new ArrayList<>();
    private final List<ImGuiComponent> scopedComponents = new ArrayList<>();
    private List<ImGuiComponent> sortedSnapshot = List.of();
    private boolean dirty = true;

    public ImGuiRegistry() {
        this(List.of());
    }

    @Inject
    public ImGuiRegistry(List<ImGuiComponent> discoveredComponents) {
        if (discoveredComponents != null) {
            for (ImGuiComponent component : discoveredComponents) {
                if (component != null && component.scope() == ImGuiScope.GLOBAL
                        && !globalComponents.contains(component)) {
                    globalComponents.add(component);
                }
            }
        }
    }

    /**
     * Registers a state-scoped component and returns an {@link AutoCloseable} handle that unregisters it.
     */
    public AutoCloseable register(ImGuiComponent component) {
        Objects.requireNonNull(component, "component");
        if (!scopedComponents.contains(component)) {
            scopedComponents.add(component);
            dirty = true;
        }
        return () -> unregister(component);
    }

    /** Unregisters a previously registered state-scoped component. */
    public void unregister(ImGuiComponent component) {
        if (component != null && scopedComponents.remove(component)) {
            dirty = true;
        }
    }

    /** Removes all state-scoped components while leaving {@link ImGuiScope#GLOBAL} components mounted. */
    public void clearScoped() {
        if (!scopedComponents.isEmpty()) {
            scopedComponents.clear();
            dirty = true;
        }
    }

    /**
     * Renders every visible component in ascending {@link ImGuiComponent#order()}, isolating component errors
     * so one failing panel cannot break the active ImGui frame.
     */
    public void renderAll() {
        if (dirty) {
            rebuildSnapshot();
        }
        for (ImGuiComponent component : sortedSnapshot) {
            if (!component.isVisible()) {
                continue;
            }
            try {
                component.render();
            } catch (Exception e) {
                log.error("[ImGuiRegistry] Error rendering {}: {}",
                        component.getClass().getSimpleName(), e.getMessage(), e);
            }
        }
    }

    private void rebuildSnapshot() {
        List<ImGuiComponent> combined = new ArrayList<>(globalComponents.size() + scopedComponents.size());
        combined.addAll(globalComponents);
        for (ImGuiComponent scoped : scopedComponents) {
            if (!combined.contains(scoped)) {
                combined.add(scoped);
            }
        }
        combined.sort(RENDER_ORDER);
        sortedSnapshot = List.copyOf(combined);
        dirty = false;
    }
}

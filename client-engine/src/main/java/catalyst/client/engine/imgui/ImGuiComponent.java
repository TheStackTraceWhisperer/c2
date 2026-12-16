package catalyst.client.engine.imgui;

/**
 * Contract for any Dear ImGui overlay or window managed by {@link ImGuiRegistry}.
 */
public interface ImGuiComponent {

    /** Renders the ImGui elements for this component on the active frame. */
    void render();

    /** Returns {@code false} to skip rendering without unregistering. */
    default boolean isVisible() {
        return true;
    }

    /** Ascending draw order; lower values render first. */
    default int order() {
        return 0;
    }

    /** Lifecycle scope determining whether Micronaut auto-mounts this component at startup. */
    default ImGuiScope scope() {
        return ImGuiScope.STATE_SCOPED;
    }
}

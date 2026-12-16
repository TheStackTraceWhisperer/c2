package catalyst.client.engine.imgui;

/**
 * Lifetime policy for an {@link ImGuiComponent} registered in {@link ImGuiRegistry}.
 */
public enum ImGuiScope {
    /** Automatically discovered via Micronaut DI and rendered for the entire engine lifetime. */
    GLOBAL,
    /** Explicitly registered and unregistered by an active application state or controller. */
    STATE_SCOPED
}

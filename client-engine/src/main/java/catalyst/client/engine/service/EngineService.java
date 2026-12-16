package catalyst.client.engine.service;

public interface EngineService {
    default void start()          {}
    default void stop()           {}
    default void update()         {}
    default void update(float dt) {}
    default void postUpdate()     {}
    default int  executionOrder() { return 0; }
}

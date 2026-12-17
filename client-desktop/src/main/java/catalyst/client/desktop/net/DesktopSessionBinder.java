package catalyst.client.desktop.net;

import catalyst.client.engine.TaskScheduler;
import catalyst.client.engine.service.ApplicationStateService;
import catalyst.client.sdk.session.ClientKeepAlive;
import catalyst.client.sdk.session.ClientSession;
import io.micronaut.context.annotation.Context;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;

/**
 * Eagerly binds {@link ClientSession} callbacks onto the engine main thread and
 * {@link ApplicationStateService} when the desktop runtime boots.
 */
@Context
@RequiredArgsConstructor
public class DesktopSessionBinder {

    private final ClientSession clientSession;
    private final ClientKeepAlive clientKeepAlive;
    private final TaskScheduler taskScheduler;
    private final ApplicationStateService stateService;

    @PostConstruct
    public void bind() {
        clientSession.setAutoReconnectEnabled(true);
        clientSession.setCallbackExecutor(taskScheduler::runOnMainThread);
        clientSession.setPacketListener(stateService::handlePacket);
        clientSession.setStepTickHook(clientKeepAlive::step);
    }
}

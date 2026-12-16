package catalyst.client.desktop.state;

import catalyst.client.engine.service.ApplicationStateService;
import io.micronaut.context.BeanProvider;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

/**
 * Lazily resolves target application states via {@link BeanProvider} so state classes
 * depend only on {@link DesktopStateTransitions}.
 */
@Singleton
@RequiredArgsConstructor
public final class DesktopStateNavigator implements DesktopStateTransitions {

    private final ApplicationStateService stateService;
    private final BeanProvider<UnauthenticatedState> unauthProvider;
    private final BeanProvider<AuthenticatedState> authProvider;
    private final BeanProvider<CharacterSelectedState> selectedProvider;
    private final BeanProvider<InGameState> inGameProvider;

    @Override
    public void toUnauthenticated() {
        stateService.changeState(unauthProvider::get);
    }

    @Override
    public void toAuthenticated(long accountId) {
        AuthenticatedState next = authProvider.get();
        next.init(accountId);
        stateService.changeState(() -> next);
    }

    @Override
    public void toCharacterSelected(long accountId, long characterId, String characterName, int zoneId) {
        CharacterSelectedState next = selectedProvider.get();
        next.init(accountId, characterId, characterName, zoneId);
        stateService.changeState(() -> next);
    }

    @Override
    public void toInGame(long accountId, long characterId, String characterName, int zoneId, long keepaliveMs) {
        InGameState next = inGameProvider.get();
        next.init(accountId, characterId, characterName, zoneId, keepaliveMs);
        stateService.changeState(() -> next);
    }
}

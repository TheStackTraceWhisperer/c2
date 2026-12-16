package catalyst.client.desktop.state;

/**
 * Navigation boundary for transitioning between desktop application states without
 * introducing cyclic dependencies among state implementations.
 */
public interface DesktopStateTransitions {

    void toUnauthenticated();

    void toAuthenticated(long accountId);

    void toCharacterSelected(long accountId, long characterId, String characterName, int zoneId);

    void toInGame(long accountId, long characterId, String characterName, int zoneId, long keepaliveMs);
}

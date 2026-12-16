package catalyst.server.lobby;

import catalyst.protocol.MessageType;
import catalyst.server.config.LobbyServerProperties;
import catalyst.server.lobby.handler.CharacterListRequestHandler;
import catalyst.server.lobby.handler.CreateCharacterRequestHandler;
import catalyst.server.lobby.handler.SelectCharacterRequestHandler;
import catalyst.server.core.AbstractBackendServer;
import catalyst.server.handler.SessionDisconnectedHandler;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Context
@Requires(env = "lobby")
public class LobbyServer extends AbstractBackendServer {

  private final CharacterListRequestHandler characterListHandler;
  private final SelectCharacterRequestHandler selectCharacterHandler;
  private final CreateCharacterRequestHandler createCharacterHandler;
  private final SessionDisconnectedHandler sessionDisconnectedHandler;

  public LobbyServer(
    LobbyServerProperties properties,
    CharacterListRequestHandler characterListHandler,
    SelectCharacterRequestHandler selectCharacterHandler,
    CreateCharacterRequestHandler createCharacterHandler,
    SessionDisconnectedHandler sessionDisconnectedHandler) {
    super("LOBBY", properties.getHost(), properties.getPort());
    this.characterListHandler = characterListHandler;
    this.selectCharacterHandler = selectCharacterHandler;
    this.createCharacterHandler = createCharacterHandler;
    this.sessionDisconnectedHandler = sessionDisconnectedHandler;
  }

  @PostConstruct
  public void init() throws Exception {
    router.register(MessageType.CHARACTER_LIST_REQUEST, characterListHandler);
    router.register(MessageType.SELECT_CHARACTER_REQUEST, selectCharacterHandler);
    router.register(MessageType.CREATE_CHARACTER_REQUEST, createCharacterHandler);
    router.register(MessageType.SESSION_DISCONNECTED, sessionDisconnectedHandler);
    start();
  }
}
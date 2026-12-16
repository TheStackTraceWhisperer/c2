package catalyst.server.lobby;

import catalyst.domain.character.JobId;
import catalyst.domain.character.NationId;
import catalyst.domain.character.RaceId;
import catalyst.server.lobby.handler.NationStartingLocation;
import catalyst.protocol.lobby.CharacterListRequest;
import catalyst.protocol.lobby.CharacterListResponse;
import catalyst.protocol.lobby.CreateCharacterRequest;
import catalyst.protocol.lobby.CreateCharacterResponse;
import catalyst.protocol.lobby.SelectCharacterRequest;
import catalyst.protocol.lobby.SelectCharacterResponse;
import catalyst.server.lobby.handler.CharacterListRequestHandler;
import catalyst.server.lobby.handler.CreateCharacterRequestHandler;
import catalyst.server.lobby.handler.SelectCharacterRequestHandler;
import catalyst.server.core.SessionContext;
import catalyst.server.login.auth.JwtTokenIssuer;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.protocol.SetSessionWorldControlMessage;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import catalyst.data.world.WorldJdbcRepository;
import catalyst.server.support.PostgresTestSupport;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class LobbyHandlersIT {

  private VirtualThreadTaskDispatcher dispatcher;

  @BeforeEach
  void setUp() {
    PostgresTestSupport.resetMutableTables();
    dispatcher = new VirtualThreadTaskDispatcher();
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  private static <T> T awaitOutbound(EmbeddedChannel ch, Class<T> type) {
    await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
      ch.runPendingTasks();
      assertThat(ch.outboundMessages()).anyMatch(type::isInstance);
    });
    return type.cast(ch.readOutbound());
  }

  private <T> T dispatchAndRead(
      CreateCharacterRequestHandler handler,
      EmbeddedChannel ch,
      CreateCharacterRequest request,
      Class<T> responseType) {
    handler.handle(ch.pipeline().firstContext(), request);
    return awaitOutbound(ch, responseType);
  }

  private CreateCharacterRequest createCharReq(String token, String name, int worldId, short raceId, short nationId, short jobId) {
    return new CreateCharacterRequest(token, worldId, name, raceId, (short) 0, (short) 1, (short) 1, (short) 1, nationId, jobId);
  }

  @Test
  @DisplayName("CreateCharacterRequestHandler validates inputs, asserts error messages, persists Windurst location, and enforces session binding")
  void testCreateCharacterValidationAndSessionBinding() {
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    CharacterRepository charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);

    AccountRecord alice = PostgresTestSupport.seedAccount("alice");
    PostgresTestSupport.seedAccount("bob");
    Instant now = Instant.now();
    sessionRepo.upsert(alice.id(), 500L, 1, null, now, now);
    String tokenAlice = issuer.issueToken(alice.id(), "alice", 15);
    CreateCharacterRequestHandler handler = new CreateCharacterRequestHandler(verifier, charRepo, sessionRepo, dispatcher);

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    try {
      ch.attr(SessionContext.SESSION_ID).set(600L);
      CreateCharacterResponse mismatchResp = dispatchAndRead(handler, ch,
        createCharReq(tokenAlice, "HeroOne", 1, RaceId.HUME_MALE, NationId.BASTOK, JobId.WARRIOR), CreateCharacterResponse.class);
      assertThat(mismatchResp.success()).isFalse();
      assertThat(mismatchResp.errorMessage()).isEqualTo("Session mismatch");

      ch.attr(SessionContext.SESSION_ID).set(500L);
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, " ", 1, RaceId.HUME_MALE, NationId.BASTOK, JobId.WARRIOR), "not be blank");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "A", 1, RaceId.HUME_MALE, NationId.BASTOK, JobId.WARRIOR), "2 and 32");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "A".repeat(33), 1, RaceId.HUME_MALE, NationId.BASTOK, JobId.WARRIOR), "2 and 32");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "HeroOne", 0, RaceId.HUME_MALE, NationId.BASTOK, JobId.WARRIOR), "world");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "HeroOne", 1, RaceId.HUME_MALE, (short) 99, JobId.WARRIOR), "nation");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "HeroOne", 1, (short) 99, NationId.BASTOK, JobId.WARRIOR), "race");
      assertValidationFailure(handler, ch, createCharReq(tokenAlice, "HeroOne", 1, RaceId.HUME_MALE, NationId.BASTOK, JobId.NPC), "job");

      CreateCharacterResponse ok = dispatchAndRead(handler, ch,
        createCharReq(tokenAlice, "HeroOne", 1, RaceId.HUME_MALE, NationId.WINDURST, JobId.THIEF), CreateCharacterResponse.class);
      assertThat(ok.success()).isTrue();
      assertThat(ok.characterId()).isPositive();
      assertThat(ok.errorMessage()).isEmpty();

      CharacterRecord saved = charRepo.findByAccountAndCharacterId(alice.id(), ok.characterId()).orElseThrow();
      assertThat(saved.nationId()).isEqualTo(NationId.WINDURST);
      assertThat(saved.zoneId()).isEqualTo(NationStartingLocation.WINDURST.zoneId);
      assertThat(saved.posX()).isEqualTo(NationStartingLocation.WINDURST.posX);
      assertThat(saved.posY()).isEqualTo(NationStartingLocation.WINDURST.posY);
      assertThat(saved.posZ()).isEqualTo(NationStartingLocation.WINDURST.posZ);
    } finally {
      ch.finishAndReleaseAll();
    }
  }

  private void assertValidationFailure(
      CreateCharacterRequestHandler handler,
      EmbeddedChannel ch,
      CreateCharacterRequest request,
      String expectedSubstring) {
    CreateCharacterResponse resp = dispatchAndRead(handler, ch, request, CreateCharacterResponse.class);
    assertThat(resp.success()).isFalse();
    assertThat(resp.errorMessage()).containsIgnoringCase(expectedSubstring);
  }

  @Test
  @DisplayName("CharacterList & SelectCharacter enforce session binding and emit control/response messages on happy & offline paths")
  void testListAndSelectSessionBinding() {
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    CharacterRepository charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    WorldJdbcRepository worldRepo = PostgresTestSupport.bean(WorldJdbcRepository.class);

    AccountRecord alice = PostgresTestSupport.seedAccount("alice_sel");
    PostgresTestSupport.seedAccount("bob_sel");
    Instant now = Instant.now();
    sessionRepo.upsert(alice.id(), 500L, 1, null, now, now);
    String tokenAlice = issuer.issueToken(alice.id(), "alice_sel", 15);
    CharacterRecord hero = charRepo.save(new CharacterRecord(
      alice.id(), 0L, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1,
      NationId.SAN_D_ORIA, JobId.WARRIOR, (short) 1, (short) 0, (short) 0,
      230, 0f, 0f, 0f, 0f, 0f, 230, 0f, 0f, 0f, now
    ));
    worldRepo.updateEndpoint(1, "127.0.0.1", 9996, "ONLINE");

    var listHandler = new CharacterListRequestHandler(verifier, charRepo, sessionRepo, dispatcher);
    var selectHandler = new SelectCharacterRequestHandler(verifier, charRepo, worldRepo, sessionRepo, dispatcher);

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(600L);
    try {
      assertRejectedListAndSelect(ch, listHandler, selectHandler, alice.id(), tokenAlice, hero.characterId());

      ch.attr(SessionContext.SESSION_ID).set(500L);
      listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(alice.id(), tokenAlice));
      CharacterListResponse okList = awaitOutbound(ch, CharacterListResponse.class);
      assertThat(okList.characters()).hasSize(1);
      assertThat(okList.characters().get(0).name()).isEqualTo("HeroOne");
      assertThat(okList.characters().get(0).zoneId()).isEqualTo(230);

      verifySelectHappyPath(ch, selectHandler, sessionRepo, alice.id(), tokenAlice, hero.characterId());

      worldRepo.updateEndpoint(1, "", 9996, "PENDING");
      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAlice, hero.characterId()));
      assertThat(awaitOutbound(ch, SelectCharacterResponse.class).success()).isFalse();
    } finally {
      ch.finishAndReleaseAll();
    }
  }

  private void assertRejectedListAndSelect(
      EmbeddedChannel ch, CharacterListRequestHandler listHandler, SelectCharacterRequestHandler selectHandler,
      long accountId, String token, long characterId) {
    listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(accountId, token));
    assertThat(awaitOutbound(ch, CharacterListResponse.class).characters()).isEmpty();
    selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(token, characterId));
    assertThat(awaitOutbound(ch, SelectCharacterResponse.class).success()).isFalse();
  }

  private void verifySelectHappyPath(
      EmbeddedChannel ch, SelectCharacterRequestHandler selectHandler, ActiveSessionJdbcRepository sessionRepo,
      long accountId, String token, long characterId) {
    selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(token, characterId));
    await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
      ch.runPendingTasks();
      assertThat(ch.outboundMessages()).hasSize(3);
    });
    assertThat((Object) ch.readOutbound()).isEqualTo(new SetSessionCharacterControlMessage(characterId));
    SetSessionWorldControlMessage worldCtrl = ch.readOutbound();
    assertThat(worldCtrl.worldId()).isEqualTo(1);
    assertThat(worldCtrl.host()).isEqualTo("127.0.0.1");
    assertThat(worldCtrl.port()).isEqualTo(9996);
    SelectCharacterResponse okSel = ch.readOutbound();
    assertThat(okSel.success()).isTrue();
    assertThat(okSel.characterId()).isEqualTo(characterId);
    assertThat(sessionRepo.findByAccountId(accountId).orElseThrow().characterId()).isEqualTo(characterId);
  }
}

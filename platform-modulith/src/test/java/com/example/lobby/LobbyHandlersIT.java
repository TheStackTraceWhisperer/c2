package com.example.lobby;

import com.example.common.protocol.JobId;
import com.example.common.protocol.NationId;
import com.example.common.protocol.RaceId;
import com.example.lobby.NationStartingLocation;
import com.example.lobby.dto.CharacterListRequest;
import com.example.lobby.dto.CharacterListResponse;
import com.example.lobby.dto.CreateCharacterRequest;
import com.example.lobby.dto.CreateCharacterResponse;
import com.example.lobby.dto.SelectCharacterRequest;
import com.example.lobby.dto.SelectCharacterResponse;
import com.example.lobby.handler.CharacterListRequestHandler;
import com.example.lobby.handler.CreateCharacterRequestHandler;
import com.example.lobby.handler.SelectCharacterRequestHandler;
import com.example.server.SessionContext;
import com.example.login.auth.JwtTokenIssuer;
import com.example.server.auth.JwtTokenVerifier;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.AccountRecord;
import com.example.server.entity.CharacterRecord;
import com.example.server.protocol.SetSessionCharacterControlMessage;
import com.example.server.protocol.SetSessionWorldControlMessage;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.WorldJdbcRepository;
import com.example.support.PostgresTestSupport;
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

  @Test
  @DisplayName("CreateCharacterRequestHandler validates inputs, asserts error messages, persists Windurst location, and enforces session binding")
  void testCreateCharacterValidationAndSessionBinding() {
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    CharacterRepository charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);

    AccountRecord alice = PostgresTestSupport.seedAccount("alice");
    AccountRecord bob = PostgresTestSupport.seedAccount("bob");
    Instant now = Instant.now();
    sessionRepo.upsert(alice.id(), 500L, 1, null, now, now);
    sessionRepo.upsert(bob.id(), 600L, 1, null, now, now);
    String tokenAlice = issuer.issueToken(alice.id(), "alice", 15);

    CreateCharacterRequestHandler handler = new CreateCharacterRequestHandler(
      verifier, charRepo, sessionRepo, dispatcher
    );

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    try {
      // Mismatched session
      ch.attr(SessionContext.SESSION_ID).set(600L);
      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse mismatchResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(mismatchResp.success()).isFalse();
      assertThat(mismatchResp.errorMessage()).isEqualTo("Session mismatch");

      // Bind to correct session 500
      ch.attr(SessionContext.SESSION_ID).set(500L);

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, " ", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse blankResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(blankResp.success()).isFalse();
      assertThat(blankResp.errorMessage()).contains("not be blank");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "A", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse shortResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(shortResp.success()).isFalse();
      assertThat(shortResp.errorMessage()).contains("2 and 32");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "A".repeat(33), RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse longResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(longResp.success()).isFalse();
      assertThat(longResp.errorMessage()).contains("2 and 32");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 0, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse worldResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(worldResp.success()).isFalse();
      assertThat(worldResp.errorMessage()).containsIgnoringCase("world");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, (short) 99, JobId.WARRIOR
      ));
      CreateCharacterResponse nationResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(nationResp.success()).isFalse();
      assertThat(nationResp.errorMessage()).containsIgnoringCase("nation");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "HeroOne", (short) 99, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse raceResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(raceResp.success()).isFalse();
      assertThat(raceResp.errorMessage()).containsIgnoringCase("race");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.NPC
      ));
      CreateCharacterResponse jobResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(jobResp.success()).isFalse();
      assertThat(jobResp.errorMessage()).containsIgnoringCase("job");

      // Valid creation persists resolved valid nationId and Windurst spawn coordinates
      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAlice, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.WINDURST, JobId.THIEF
      ));
      CreateCharacterResponse ok = awaitOutbound(ch, CreateCharacterResponse.class);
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

  @Test
  @DisplayName("CharacterList & SelectCharacter enforce session binding and emit control/response messages on happy & offline paths")
  void testListAndSelectSessionBinding() {
    JwtTokenIssuer issuer = PostgresTestSupport.bean(JwtTokenIssuer.class);
    JwtTokenVerifier verifier = PostgresTestSupport.bean(JwtTokenVerifier.class);
    CharacterRepository charRepo = PostgresTestSupport.bean(CharacterRepository.class);
    ActiveSessionJdbcRepository sessionRepo = PostgresTestSupport.bean(ActiveSessionJdbcRepository.class);
    WorldJdbcRepository worldRepo = PostgresTestSupport.bean(WorldJdbcRepository.class);

    AccountRecord alice = PostgresTestSupport.seedAccount("alice_sel");
    AccountRecord bob = PostgresTestSupport.seedAccount("bob_sel");
    Instant now = Instant.now();
    sessionRepo.upsert(alice.id(), 500L, 1, null, now, now);
    sessionRepo.upsert(bob.id(), 600L, 1, null, now, now);
    String tokenAlice = issuer.issueToken(alice.id(), "alice_sel", 15);

    CharacterRecord hero = charRepo.save(new CharacterRecord(
      alice.id(), 0L, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1,
      NationId.SAN_D_ORIA, JobId.WARRIOR, (short) 1, (short) 0, (short) 0,
      230, 0f, 0f, 0f, 0f, 0f, 230, 0f, 0f, 0f, now
    ));
    worldRepo.updateEndpoint(1, "127.0.0.1", 9996, "ONLINE");

    CharacterListRequestHandler listHandler = new CharacterListRequestHandler(verifier, charRepo, sessionRepo, dispatcher);
    SelectCharacterRequestHandler selectHandler = new SelectCharacterRequestHandler(
      verifier, charRepo, worldRepo, sessionRepo, dispatcher
    );

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(600L); // Wrong session for alice
    try {
      listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(alice.id(), tokenAlice));
      CharacterListResponse rejectedList = awaitOutbound(ch, CharacterListResponse.class);
      assertThat(rejectedList.characters()).isEmpty();

      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAlice, hero.characterId()));
      SelectCharacterResponse rejectedSel = awaitOutbound(ch, SelectCharacterResponse.class);
      assertThat(rejectedSel.success()).isFalse();

      // Happy path on session 500
      ch.attr(SessionContext.SESSION_ID).set(500L);
      listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(alice.id(), tokenAlice));
      CharacterListResponse okList = awaitOutbound(ch, CharacterListResponse.class);
      assertThat(okList.characters()).hasSize(1);
      assertThat(okList.characters().get(0).name()).isEqualTo("HeroOne");
      assertThat(okList.characters().get(0).zoneId()).isEqualTo(230);

      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAlice, hero.characterId()));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        ch.runPendingTasks();
        assertThat(ch.outboundMessages()).hasSize(3);
      });
      assertThat((Object) ch.readOutbound()).isEqualTo(new SetSessionCharacterControlMessage(hero.characterId()));
      SetSessionWorldControlMessage worldCtrl = ch.readOutbound();
      assertThat(worldCtrl.worldId()).isEqualTo(1);
      assertThat(worldCtrl.host()).isEqualTo("127.0.0.1");
      assertThat(worldCtrl.port()).isEqualTo(9996);
      SelectCharacterResponse okSel = ch.readOutbound();
      assertThat(okSel.success()).isTrue();
      assertThat(okSel.characterId()).isEqualTo(hero.characterId());
      assertThat(sessionRepo.findByAccountId(alice.id()).orElseThrow().characterId()).isEqualTo(hero.characterId());

      // Offline world row in Postgres rejects gracefully
      worldRepo.updateEndpoint(1, "", 9996, "PENDING");
      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAlice, hero.characterId()));
      SelectCharacterResponse offlineResp = awaitOutbound(ch, SelectCharacterResponse.class);
      assertThat(offlineResp.success()).isFalse();
    } finally {
      ch.finishAndReleaseAll();
    }
  }
}

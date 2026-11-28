package com.example.lobby;

import com.example.common.protocol.JobId;
import com.example.common.protocol.NationId;
import com.example.common.protocol.RaceId;
import com.example.lobby.NationStartingLocation;
import com.example.lobby.dto.*;
import com.example.lobby.handler.CharacterListRequestHandler;
import com.example.lobby.handler.CreateCharacterRequestHandler;
import com.example.lobby.handler.SelectCharacterRequestHandler;
import com.example.login.auth.JwtTokenIssuer;
import com.example.server.SessionContext;
import com.example.server.auth.JwtTokenVerifier;
import com.example.server.auth.RsaKeyProvider;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.ActiveSessionRecord;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.WorldRecord;
import com.example.server.protocol.SetSessionCharacterControlMessage;
import com.example.server.protocol.SetSessionWorldControlMessage;
import com.example.server.repository.ActiveSessionJdbcRepository;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.WorldJdbcRepository;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class LobbyHandlersTest {

  private VirtualThreadTaskDispatcher dispatcher;

  @BeforeEach
  void setUp() {
    dispatcher = new VirtualThreadTaskDispatcher();
  }

  @AfterEach
  void tearDown() {
    dispatcher.shutdown();
  }

  static class RecordingCharRepo extends CharacterRepository {
    final List<CharacterRecord> saved = new ArrayList<>();

    RecordingCharRepo() {
      super(null);
    }

    @Override
    public List<CharacterRecord> findByAccountId(long accountId) {
      return saved.stream().filter(c -> c.accountId() == accountId).toList();
    }

    @Override
    public Optional<CharacterRecord> findByAccountAndCharacterId(long accountId, long characterId) {
      return saved.stream().filter(c -> c.accountId() == accountId && c.characterId() == characterId).findFirst();
    }

    @Override
    public CharacterRecord save(CharacterRecord record) {
      CharacterRecord withId = new CharacterRecord(
        record.accountId(), 1001L, record.worldId(), record.name(),
        record.raceId(), record.gender(), record.faceId(), record.hairId(), record.sizeId(),
        record.nationId(), record.mainJobId(), record.mainJobLevel(), record.subJobId(), record.subJobLevel(),
        record.zoneId(), record.posX(), record.posY(), record.posZ(), record.rotYaw(), record.rotPitch(),
        record.hpZoneId(), record.hpPosX(), record.hpPosY(), record.hpPosZ(), record.lastSavedAt()
      );
      saved.add(withId);
      return withId;
    }
  }

  private static ActiveSessionJdbcRepository sessionRepo(Map<Long, ActiveSessionRecord> byAccount) {
    List<long[]> updatedCharIds = Collections.synchronizedList(new ArrayList<>());
    return (ActiveSessionJdbcRepository) Proxy.newProxyInstance(
      ActiveSessionJdbcRepository.class.getClassLoader(),
      new Class<?>[]{ActiveSessionJdbcRepository.class},
      (proxy, method, args) -> switch (method.getName()) {
        case "findByAccountId" -> Optional.ofNullable(byAccount.get((Long) args[0]));
        case "findBySessionId" -> {
          long sid = (Long) args[0];
          yield byAccount.values().stream().filter(r -> r.sessionId() == sid).findFirst();
        }
        case "updateCharacterId" -> {
          long aid = (Long) args[0];
          Long cid = (Long) args[1];
          updatedCharIds.add(new long[]{aid, cid != null ? cid : -1L});
          ActiveSessionRecord existing = byAccount.get(aid);
          if (existing != null) {
            byAccount.put(aid, new ActiveSessionRecord(
              existing.accountId(), existing.sessionId(), existing.gatewayNode(), cid, existing.loginTime(), existing.lastPing()
            ));
          }
          yield null;
        }
        default -> null;
      }
    );
  }

  private static WorldJdbcRepository worldRepo(boolean online) {
    return (WorldJdbcRepository) Proxy.newProxyInstance(
      WorldJdbcRepository.class.getClassLoader(),
      new Class<?>[]{WorldJdbcRepository.class},
      (proxy, method, args) -> {
        if ("findById".equals(method.getName()) && Integer.valueOf(1).equals(args[0]) && online) {
          return Optional.of(new WorldRecord(1, "Asura", "127.0.0.1", 9996, "ONLINE", 4000, Instant.now()));
        }
        return Optional.empty();
      }
    );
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
    RsaKeyProvider keys = new RsaKeyProvider(null, null, null, null);
    String tokenAcc10 = new JwtTokenIssuer(keys).issueToken(10L, "alice", 15);
    JwtTokenVerifier verifier = new JwtTokenVerifier(keys);
    RecordingCharRepo charRepo = new RecordingCharRepo();

    Map<Long, ActiveSessionRecord> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    sessions.put(10L, new ActiveSessionRecord(10L, 500L, 1, null, Instant.now(), Instant.now()));
    sessions.put(20L, new ActiveSessionRecord(20L, 600L, 1, null, Instant.now(), Instant.now()));

    CreateCharacterRequestHandler handler = new CreateCharacterRequestHandler(
      verifier, charRepo, sessionRepo(sessions), dispatcher
    );

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    try {
      // Mismatched session
      ch.attr(SessionContext.SESSION_ID).set(600L);
      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse mismatchResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(mismatchResp.success()).isFalse();
      assertThat(mismatchResp.errorMessage()).isEqualTo("Session mismatch");

      // Bind to correct session 500
      ch.attr(SessionContext.SESSION_ID).set(500L);

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, " ", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse blankResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(blankResp.success()).isFalse();
      assertThat(blankResp.errorMessage()).contains("not be blank");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "A", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse shortResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(shortResp.success()).isFalse();
      assertThat(shortResp.errorMessage()).contains("2 and 32");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "A".repeat(33), RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse longResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(longResp.success()).isFalse();
      assertThat(longResp.errorMessage()).contains("2 and 32");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 0, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse worldResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(worldResp.success()).isFalse();
      assertThat(worldResp.errorMessage()).containsIgnoringCase("world");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, (short) 99, JobId.WARRIOR
      ));
      CreateCharacterResponse nationResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(nationResp.success()).isFalse();
      assertThat(nationResp.errorMessage()).containsIgnoringCase("nation");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "HeroOne", (short) 99, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.WARRIOR
      ));
      CreateCharacterResponse raceResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(raceResp.success()).isFalse();
      assertThat(raceResp.errorMessage()).containsIgnoringCase("race");

      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.BASTOK, JobId.NPC
      ));
      CreateCharacterResponse jobResp = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(jobResp.success()).isFalse();
      assertThat(jobResp.errorMessage()).containsIgnoringCase("job");

      // Valid creation persists resolved valid nationId and Windurst spawn coordinates
      handler.handle(ch.pipeline().firstContext(), new CreateCharacterRequest(
        tokenAcc10, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1, NationId.WINDURST, JobId.THIEF
      ));
      CreateCharacterResponse ok = awaitOutbound(ch, CreateCharacterResponse.class);
      assertThat(ok.success()).isTrue();
      assertThat(ok.characterId()).isEqualTo(1001L);
      assertThat(ok.errorMessage()).isEmpty();
      assertThat(charRepo.saved).hasSize(1);
      CharacterRecord saved = charRepo.saved.get(0);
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
    RsaKeyProvider keys = new RsaKeyProvider(null, null, null, null);
    String tokenAcc10 = new JwtTokenIssuer(keys).issueToken(10L, "alice", 15);
    JwtTokenVerifier verifier = new JwtTokenVerifier(keys);
    RecordingCharRepo charRepo = new RecordingCharRepo();
    charRepo.save(new CharacterRecord(
      10L, 1001L, 1, "HeroOne", RaceId.HUME_MALE, (short) 0, (short) 1, (short) 1, (short) 1,
      NationId.SAN_D_ORIA, JobId.WARRIOR, (short) 1, (short) 0, (short) 0,
      230, 0f, 0f, 0f, 0f, 0f, 230, 0f, 0f, 0f, Instant.now()
    ));

    Map<Long, ActiveSessionRecord> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    sessions.put(10L, new ActiveSessionRecord(10L, 500L, 1, null, Instant.now(), Instant.now()));
    sessions.put(20L, new ActiveSessionRecord(20L, 600L, 1, null, Instant.now(), Instant.now()));
    ActiveSessionJdbcRepository sessionRepo = sessionRepo(sessions);

    CharacterListRequestHandler listHandler = new CharacterListRequestHandler(verifier, charRepo, sessionRepo, dispatcher);
    SelectCharacterRequestHandler selectHandler = new SelectCharacterRequestHandler(
      verifier, charRepo, worldRepo(true), sessionRepo, dispatcher
    );

    EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
    ch.attr(SessionContext.SESSION_ID).set(600L); // Wrong session for account 10
    try {
      listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(10L, tokenAcc10));
      CharacterListResponse rejectedList = awaitOutbound(ch, CharacterListResponse.class);
      assertThat(rejectedList.characters()).isEmpty();

      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAcc10, 1001L));
      SelectCharacterResponse rejectedSel = awaitOutbound(ch, SelectCharacterResponse.class);
      assertThat(rejectedSel.success()).isFalse();

      // Happy path on session 500
      ch.attr(SessionContext.SESSION_ID).set(500L);
      listHandler.handle(ch.pipeline().firstContext(), new CharacterListRequest(10L, tokenAcc10));
      CharacterListResponse okList = awaitOutbound(ch, CharacterListResponse.class);
      assertThat(okList.characters()).hasSize(1);
      assertThat(okList.characters().get(0).name()).isEqualTo("HeroOne");
      assertThat(okList.characters().get(0).zoneId()).isEqualTo(230);

      selectHandler.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAcc10, 1001L));
      await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
        ch.runPendingTasks();
        assertThat(ch.outboundMessages()).hasSize(3);
      });
      assertThat((Object) ch.readOutbound()).isEqualTo(new SetSessionCharacterControlMessage(1001L));
      SetSessionWorldControlMessage worldCtrl = ch.readOutbound();
      assertThat(worldCtrl.worldId()).isEqualTo(1);
      assertThat(worldCtrl.host()).isEqualTo("127.0.0.1");
      assertThat(worldCtrl.port()).isEqualTo(9996);
      SelectCharacterResponse okSel = ch.readOutbound();
      assertThat(okSel.success()).isTrue();
      assertThat(okSel.characterId()).isEqualTo(1001L);
      assertThat(sessions.get(10L).characterId()).isEqualTo(1001L);

      // Unavailable WorldRecord rejects gracefully
      SelectCharacterRequestHandler offlineSelect = new SelectCharacterRequestHandler(
        verifier, charRepo, worldRepo(false), sessionRepo, dispatcher
      );
      offlineSelect.handle(ch.pipeline().firstContext(), new SelectCharacterRequest(tokenAcc10, 1001L));
      SelectCharacterResponse offlineResp = awaitOutbound(ch, SelectCharacterResponse.class);
      assertThat(offlineResp.success()).isFalse();
    } finally {
      ch.finishAndReleaseAll();
    }
  }
}

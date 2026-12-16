package catalyst.server.lobby.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.lobby.CharacterListRequest;
import catalyst.protocol.lobby.CharacterListResponse;
import catalyst.protocol.lobby.CharacterSummary;
import catalyst.server.core.SessionContext;
import catalyst.server.auth.TokenClaims;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

@Slf4j
@Singleton
public class CharacterListRequestHandler implements PacketHandler<CharacterListRequest> {

  private final JwtTokenVerifier tokenVerifier;
  private final CharacterRepository characterRepository;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;

  @Inject
  public CharacterListRequestHandler(
    JwtTokenVerifier tokenVerifier,
    CharacterRepository characterRepository,
    ActiveSessionJdbcRepository activeSessionRepository,
    VirtualThreadTaskDispatcher dispatcher) {
    this.tokenVerifier = tokenVerifier;
    this.characterRepository = characterRepository;
    this.activeSessionRepository = activeSessionRepository;
    this.dispatcher = dispatcher;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, CharacterListRequest packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (sessionId == null || sessionId <= 0L) {
      log.error("[LOBBY-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    dispatcher.dispatch(ctx, () -> {
      log.info("[LOBBY-SERVER] Fetching character list for Session #{}", sessionId);

      Optional<TokenClaims> claimsOpt = tokenVerifier.verify(packet.authToken());
      if (claimsOpt.isEmpty()) {
        log.warn("[LOBBY-SERVER] Unauthorized character list query from Session #{}: invalid or expired token", sessionId);
        ctx.writeAndFlush(new CharacterListResponse(0L, Collections.emptyList()));
        return;
      }

      TokenClaims claims = claimsOpt.get();
      if (!LobbySessionValidator.isSessionAuthorized(activeSessionRepository, sessionId, claims.accountId())) {
        log.warn("[LOBBY-SERVER] Session mismatch for character list query: Session #{} vs accountId={}",
          sessionId, claims.accountId());
        ctx.writeAndFlush(new CharacterListResponse(0L, Collections.emptyList()));
        return;
      }

      log.info("[LOBBY-SERVER] Verified accountId={} for character list query", claims.accountId());

      List<CharacterRecord> records = characterRepository.findByAccountId(claims.accountId());
      List<CharacterSummary> summaries = records.stream()
        .map(r -> new CharacterSummary(
          r.characterId(),
          r.name(),
          r.worldId(),
          r.raceId(),
          r.gender(),
          r.zoneId(),
          (int) r.mainJobLevel(),
          r.nationId(),
          r.mainJobId(),
          r.subJobId(),
          r.faceId(),
          r.hairId(),
          r.sizeId()
        ))
        .toList();

      ctx.writeAndFlush(new CharacterListResponse(claims.accountId(), summaries));
    });
  }
}
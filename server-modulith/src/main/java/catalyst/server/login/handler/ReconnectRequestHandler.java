package catalyst.server.login.handler;

import catalyst.data.world.WorldJdbcRepository;
import catalyst.data.world.WorldRecord;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.auth.TokenClaims;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.core.SessionContext;
import catalyst.server.core.SessionIdCodec;
import catalyst.server.entity.ActiveSessionRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.protocol.SetSessionWorldControlMessage;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;

@Slf4j
@Singleton
public class ReconnectRequestHandler implements PacketHandler<ReconnectRequest> {

  private static final long DEFAULT_SESSION_LEASE_SECONDS = 120L;

  private final JwtTokenVerifier tokenVerifier;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;
  @Nullable private final CharacterRepository characterRepository;
  @Nullable private final WorldJdbcRepository worldRepository;
  private final long sessionLeaseSeconds;

  public ReconnectRequestHandler(
      JwtTokenVerifier tokenVerifier,
      ActiveSessionJdbcRepository activeSessionRepository,
      VirtualThreadTaskDispatcher dispatcher) {
    this(tokenVerifier, activeSessionRepository, dispatcher, null, null, DEFAULT_SESSION_LEASE_SECONDS);
  }

  @Inject
  public ReconnectRequestHandler(
      JwtTokenVerifier tokenVerifier,
      ActiveSessionJdbcRepository activeSessionRepository,
      VirtualThreadTaskDispatcher dispatcher,
      @Nullable CharacterRepository characterRepository,
      @Nullable WorldJdbcRepository worldRepository,
      @Value("${app.login.session-lease-seconds:120}") long sessionLeaseSeconds) {
    this.tokenVerifier = tokenVerifier;
    this.activeSessionRepository = activeSessionRepository;
    this.dispatcher = dispatcher;
    this.characterRepository = characterRepository;
    this.worldRepository = worldRepository;
    this.sessionLeaseSeconds = Math.max(1L, sessionLeaseSeconds);
  }

  @Override
  public void handle(ChannelHandlerContext ctx, ReconnectRequest packet) {
    Long newSessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (newSessionId == null || newSessionId <= 0L) {
      log.error("[LOGIN-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    dispatcher.dispatch(ctx, () -> processReconnect(ctx, newSessionId, packet.authToken()));
  }

  private void processReconnect(ChannelHandlerContext ctx, long newSessionId, String authToken) {
    log.info("[LOGIN-SERVER] Reconnection attempt from Session #{}", newSessionId);

    Optional<TokenClaims> claimsOpt = tokenVerifier.verify(authToken);
    if (claimsOpt.isEmpty()) {
      log.warn("[LOGIN-SERVER] Reconnection rejected for Session #{}: invalid or expired JWT", newSessionId);
      ctx.writeAndFlush(new ReconnectResponse(false, 0L, 0L, "Invalid or expired session token"));
      return;
    }

    long accountId = claimsOpt.get().accountId();
    Instant now = Instant.now();
    Instant staleCutoff = now.minusSeconds(sessionLeaseSeconds);
    Optional<ActiveSessionRecord> existingOpt = activeSessionRepository.findByAccountId(accountId);
    if (isOwnedByLiveOtherSession(existingOpt, newSessionId, staleCutoff)) {
      log.warn("[LOGIN-SERVER] Reconnection rejected for Session #{}: Account #{} is active on Session #{}",
        newSessionId, accountId, existingOpt.get().sessionId());
      ctx.writeAndFlush(new ReconnectResponse(false, 0L, 0L, "Account is already logged in on another connection"));
      return;
    }

    long restoredCharacterId = resolveCharacterId(existingOpt);
    Long characterIdToStore = (restoredCharacterId > 0L) ? restoredCharacterId : null;
    int gatewayNode = SessionIdCodec.extractGatewayNodeId(newSessionId);
    long claimed = activeSessionRepository.updateClaimSession(
      accountId, newSessionId, gatewayNode, characterIdToStore,
      existingOpt.map(ActiveSessionRecord::loginTime).orElse(now), now, staleCutoff
    );
    if (claimed == 0L) {
      log.warn("[LOGIN-SERVER] Concurrent reconnect conflict for Session #{}: Account #{}", newSessionId, accountId);
      ctx.writeAndFlush(new ReconnectResponse(false, 0L, 0L, "Account is already logged in on another connection"));
      return;
    }

    emitControlAndResponse(ctx, newSessionId, accountId, restoredCharacterId);
  }

  private static boolean isOwnedByLiveOtherSession(
      Optional<ActiveSessionRecord> existingOpt, long newSessionId, Instant staleCutoff) {
    if (existingOpt.isEmpty()) {
      return false;
    }
    ActiveSessionRecord existing = existingOpt.get();
    if (existing.sessionId() == newSessionId) {
      return false;
    }
    return existing.lastPing() != null && !existing.lastPing().isBefore(staleCutoff);
  }

  private void emitControlAndResponse(
      ChannelHandlerContext ctx, long newSessionId, long accountId, long restoredCharacterId) {
    log.info("[LOGIN-SERVER] Reconnection approved for Session #{}: accountId={}, characterId={}",
      newSessionId, accountId, restoredCharacterId);
    ctx.write(new SetSessionAuthStateControlMessage(true, accountId));
    if (restoredCharacterId > 0L) {
      ctx.write(new SetSessionCharacterControlMessage(restoredCharacterId));
      emitWorldControlIfAvailable(ctx, accountId, restoredCharacterId);
    }
    ctx.writeAndFlush(new ReconnectResponse(true, accountId, restoredCharacterId, ""));
  }

  private void emitWorldControlIfAvailable(ChannelHandlerContext ctx, long accountId, long characterId) {
    if (characterRepository == null || worldRepository == null) {
      return;
    }
    Optional<CharacterRecord> charOpt = characterRepository.findByAccountAndCharacterId(accountId, characterId);
    if (charOpt.isEmpty()) {
      return;
    }
    Optional<WorldRecord> worldOpt = worldRepository.findById(charOpt.get().worldId());
    if (worldOpt.isEmpty()) {
      return;
    }
    WorldRecord world = worldOpt.get();
    if (world.host() != null && !world.host().isBlank()) {
      ctx.write(new SetSessionWorldControlMessage(world.id(), world.host(), world.port()));
    }
  }

  private static long resolveCharacterId(Optional<ActiveSessionRecord> existingOpt) {
    if (existingOpt.isEmpty()) {
      return 0L;
    }
    Long characterId = existingOpt.get().characterId();
    return (characterId != null && characterId > 0L) ? characterId : 0L;
  }
}

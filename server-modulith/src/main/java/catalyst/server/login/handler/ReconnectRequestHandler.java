package catalyst.server.login.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.server.core.SessionContext;
import catalyst.server.auth.TokenClaims;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.ActiveSessionRecord;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class ReconnectRequestHandler implements PacketHandler<ReconnectRequest> {

  private final JwtTokenVerifier tokenVerifier;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;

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
    Optional<ActiveSessionRecord> existingOpt = activeSessionRepository.findByAccountId(accountId);
    if (existingOpt.isPresent() && existingOpt.get().sessionId() != newSessionId) {
      log.warn("[LOGIN-SERVER] Reconnection rejected for Session #{}: Account #{} is active on Session #{}",
        newSessionId, accountId, existingOpt.get().sessionId());
      ctx.writeAndFlush(new ReconnectResponse(false, 0L, 0L, "Account is already logged in on another connection"));
      return;
    }

    long restoredCharacterId = resolveCharacterId(existingOpt);
    Long characterIdToStore = (restoredCharacterId > 0L) ? restoredCharacterId : null;
    Instant now = Instant.now();
    activeSessionRepository.upsert(
      accountId, newSessionId, 1, characterIdToStore,
      existingOpt.map(ActiveSessionRecord::loginTime).orElse(now), now
    );

    log.info("[LOGIN-SERVER] Reconnection approved for Session #{}: accountId={}, characterId={}",
      newSessionId, accountId, restoredCharacterId);
    ctx.write(new SetSessionAuthStateControlMessage(true, accountId));
    if (restoredCharacterId > 0L) {
      ctx.write(new SetSessionCharacterControlMessage(restoredCharacterId));
    }
    ctx.writeAndFlush(new ReconnectResponse(true, accountId, restoredCharacterId, ""));
  }

  private static long resolveCharacterId(Optional<ActiveSessionRecord> existingOpt) {
    if (existingOpt.isEmpty()) {
      return 0L;
    }
    Long characterId = existingOpt.get().characterId();
    return (characterId != null && characterId > 0L) ? characterId : 0L;
  }
}

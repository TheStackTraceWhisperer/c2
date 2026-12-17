package catalyst.server.login.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.login.TokenRefreshRequest;
import catalyst.protocol.login.TokenRefreshResponse;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.auth.TokenClaims;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.core.SessionContext;
import catalyst.server.entity.ActiveSessionRecord;
import catalyst.server.login.auth.JwtTokenIssuer;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Refreshes a valid authenticated session's JWT without requiring re-login so long-lived
 * connections can survive gateway failover past the initial 15-minute token window.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor
public class TokenRefreshRequestHandler implements PacketHandler<TokenRefreshRequest> {

  private static final long TOKEN_DURATION_MINUTES = 15L;

  private final JwtTokenVerifier tokenVerifier;
  private final JwtTokenIssuer tokenIssuer;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;

  @Override
  public void handle(ChannelHandlerContext ctx, TokenRefreshRequest packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (sessionId == null || sessionId <= 0L) {
      log.error("[LOGIN-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    String authToken = packet != null ? packet.authToken() : null;
    dispatcher.dispatch(ctx, () -> processRefresh(ctx, sessionId, authToken));
  }

  private void processRefresh(ChannelHandlerContext ctx, long sessionId, String authToken) {
    if (authToken == null || authToken.isBlank()) {
      ctx.writeAndFlush(new TokenRefreshResponse(false, "", 0L, "Missing session token"));
      return;
    }

    Optional<TokenClaims> claimsOpt = tokenVerifier.verify(authToken);
    if (claimsOpt.isEmpty()) {
      log.warn("[LOGIN-SERVER] Token refresh rejected for Session #{}: invalid or expired JWT", sessionId);
      ctx.writeAndFlush(new TokenRefreshResponse(false, "", 0L, "Invalid or expired session token"));
      return;
    }

    TokenClaims claims = claimsOpt.get();
    Optional<ActiveSessionRecord> sessionOpt = activeSessionRepository.findBySessionId(sessionId);
    if (sessionOpt.isEmpty() || sessionOpt.get().accountId() != claims.accountId()) {
      log.warn("[LOGIN-SERVER] Token refresh rejected for Session #{}: session mismatch for accountId={}",
          sessionId, claims.accountId());
      ctx.writeAndFlush(new TokenRefreshResponse(false, "", 0L, "Session mismatch"));
      return;
    }

    activeSessionRepository.updateLastPing(sessionId, Instant.now());
    String refreshedToken = tokenIssuer.issueToken(claims.accountId(), claims.username(), TOKEN_DURATION_MINUTES);
    long expiresAtEpochMs = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(TOKEN_DURATION_MINUTES);
    log.debug("[LOGIN-SERVER] Issued refreshed JWT for Session #{} (accountId={})", sessionId, claims.accountId());
    ctx.writeAndFlush(new TokenRefreshResponse(true, refreshedToken, expiresAtEpochMs, ""));
  }
}

package catalyst.server.login.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.server.login.auth.JwtTokenIssuer;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.LoginResponse;
import catalyst.server.core.SessionContext;
import catalyst.server.core.SessionIdCodec;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.ActiveSessionRecord;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.repository.AccountRepository;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.security.Argon2PasswordEncoder;
import io.micronaut.context.annotation.Value;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Semaphore;

@Slf4j
@Singleton
public class LoginRequestHandler implements PacketHandler<LoginRequest> {

  private static final int MAX_CONCURRENT_ARGON2 = 4;
  private static final long DEFAULT_SESSION_LEASE_SECONDS = 120L;

  private final AccountRepository accountRepository;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final Argon2PasswordEncoder passwordEncoder;
  private final JwtTokenIssuer tokenIssuer;
  private final VirtualThreadTaskDispatcher dispatcher;
  private final boolean autoRegister;
  private final long sessionLeaseSeconds;
  private final Semaphore argon2Semaphore = new Semaphore(MAX_CONCURRENT_ARGON2);

  public LoginRequestHandler(
    AccountRepository accountRepository,
    ActiveSessionJdbcRepository activeSessionRepository,
    Argon2PasswordEncoder passwordEncoder,
    JwtTokenIssuer tokenIssuer,
    VirtualThreadTaskDispatcher dispatcher,
    boolean autoRegister) {
    this(
      accountRepository,
      activeSessionRepository,
      passwordEncoder,
      tokenIssuer,
      dispatcher,
      autoRegister,
      DEFAULT_SESSION_LEASE_SECONDS
    );
  }

  @Inject
  public LoginRequestHandler(
    AccountRepository accountRepository,
    ActiveSessionJdbcRepository activeSessionRepository,
    Argon2PasswordEncoder passwordEncoder,
    JwtTokenIssuer tokenIssuer,
    VirtualThreadTaskDispatcher dispatcher,
    @Value("${app.login.auto-register:true}") boolean autoRegister,
    @Value("${app.login.session-lease-seconds:120}") long sessionLeaseSeconds) {
    this.accountRepository = accountRepository;
    this.activeSessionRepository = activeSessionRepository;
    this.passwordEncoder = passwordEncoder;
    this.tokenIssuer = tokenIssuer;
    this.dispatcher = dispatcher;
    this.autoRegister = autoRegister;
    this.sessionLeaseSeconds = Math.max(1L, sessionLeaseSeconds);
  }

  @Override
  public void handle(ChannelHandlerContext ctx, LoginRequest packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (sessionId == null || sessionId <= 0L) {
      log.error("[LOGIN-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    if (!isValidCredentialsShape(packet)) {
      log.warn("[LOGIN-SERVER] Rejected malformed login request from Session #{}", sessionId);
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Invalid username or password"));
      return;
    }

    String username = packet.username();
    String password = packet.password();
    dispatcher.dispatch(ctx, () -> processLogin(ctx, sessionId, username, password));
  }

  private static boolean isValidCredentialsShape(LoginRequest packet) {
    return packet != null
      && packet.username() != null && !packet.username().isBlank() && packet.username().length() <= 64
      && packet.password() != null && !packet.password().isEmpty() && packet.password().length() <= 128;
  }

  private void processLogin(ChannelHandlerContext ctx, long sessionId, String username, String password) {
    log.info("[LOGIN-SERVER] Auth attempt from Session #{}: user='{}'", sessionId, username);
    AccountRecord account = resolveOrRegisterAccount(ctx, username, password);
    if (account == null) {
      return;
    }

    long accountId = account.id();
    Instant now = Instant.now();
    Instant staleCutoff = now.minusSeconds(sessionLeaseSeconds);
    int gatewayNode = SessionIdCodec.extractGatewayNodeId(sessionId);
    long claimed = activeSessionRepository.updateClaimSession(
      accountId, sessionId, gatewayNode, null, now, now, staleCutoff
    );
    if (claimed == 0L) {
      log.warn("[LOGIN-SERVER] Duplicate login rejected: Account #{} already holds an active session", accountId);
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Account is already logged in"));
      return;
    }

    String token = tokenIssuer.issueToken(accountId, account.username(), 15);
    log.info("[LOGIN-SERVER] Auth success for user='{}' (Account #{}, Session #{})", username, accountId, sessionId);
    ctx.write(new SetSessionAuthStateControlMessage(true, accountId));
    ctx.writeAndFlush(new LoginResponse(true, accountId, token, ""));
  }

  private AccountRecord resolveOrRegisterAccount(ChannelHandlerContext ctx, String username, String password) {
    Optional<AccountRecord> accountOpt = accountRepository.findByUsername(username);
    if (accountOpt.isPresent()) {
      AccountRecord existing = accountOpt.get();
      return verifyExistingAccount(ctx, username, password, existing) ? existing : null;
    }
    if (!autoRegister) {
      log.warn("[LOGIN-SERVER] Auth failed: unknown user='{}' (auto-register disabled)", username);
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Invalid credentials"));
      return null;
    }
    log.info("[LOGIN-SERVER] Account '{}' does not exist. Auto-registering new account...", username);
    String hash = hashWithLimit(password);
    try {
      return accountRepository.save(AccountRecord.of(username, username + "@ffxi.internal", hash));
    } catch (Exception e) {
      log.warn("[LOGIN-SERVER] Auto-registration failed for user='{}': {}", username, e.getMessage());
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Registration failed"));
      return null;
    }
  }

  private boolean verifyExistingAccount(ChannelHandlerContext ctx, String username, String password, AccountRecord account) {
    if (!"ACTIVE".equalsIgnoreCase(account.status())) {
      log.warn("[LOGIN-SERVER] Auth rejected: account '{}' has status '{}'", username, account.status());
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Account is not active"));
      return false;
    }
    if (!verifyWithLimit(password, account.passwordHash())) {
      log.warn("[LOGIN-SERVER] Auth failed: password mismatch for user='{}'", username);
      ctx.writeAndFlush(new LoginResponse(false, 0L, "", "Invalid credentials"));
      return false;
    }
    return true;
  }

  private String hashWithLimit(String rawPassword) {
    acquireArgon2();
    try {
      return passwordEncoder.encode(rawPassword);
    } finally {
      argon2Semaphore.release();
    }
  }

  private boolean verifyWithLimit(String rawPassword, String encodedHash) {
    acquireArgon2();
    try {
      return passwordEncoder.matches(rawPassword, encodedHash);
    } finally {
      argon2Semaphore.release();
    }
  }

  private void acquireArgon2() {
    try {
      argon2Semaphore.acquire();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for Argon2 permit", e);
    }
  }
}

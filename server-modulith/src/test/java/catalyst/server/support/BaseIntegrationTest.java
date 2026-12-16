package catalyst.server.support;

import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.handler.*;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.PingMessage;
import catalyst.server.lobby.handler.NationStartingLocation;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.LoginResponse;
import catalyst.server.entity.AccountRecord;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.repository.AccountRepository;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import catalyst.server.security.Argon2PasswordEncoder;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Map.entry;

@Tag("requires-cluster")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@MicronautTest(environments = "test-driver")
public abstract class BaseIntegrationTest implements TestPropertyProvider {

  public static final long TEST_ACCOUNT_ID = 92668751L;
  public static final String TEST_USERNAME = "admin";
  public static final String TEST_PASSWORD = "secret123";

  public static final long TEST_ACCOUNT_ID_2 = 92668752L;
  public static final String TEST_USERNAME_2 = "player2";
  public static final String TEST_PASSWORD_2 = "secret456";

  /** Argon2id (64 MiB, t=3) login verification needs extra headroom on constrained 2-vCPU hosts. */
  protected static final long LOGIN_TIMEOUT_SECONDS = 15L;

  @Override
  public Map<String, String> getProperties() {
    return Map.ofEntries(
      entry("datasources.default.url", System.getProperty("datasources.default.url", "jdbc:postgresql://localhost:5432/mmo_platform")),
      entry("datasources.default.username", "postgres"),
      entry("datasources.default.password", "postgres"),
      entry("datasources.default.driver-class-name", "org.postgresql.Driver"),
      entry("datasources.default.maximum-pool-size", "3"),
      entry("datasources.default.minimum-idle", "1"),
      entry("flyway.datasources.default.enabled", "false"),
      entry("app.gateway.host", System.getProperty("app.gateway.host", "127.0.0.1")),
      entry("app.gateway.port", System.getProperty("app.gateway.port", "8888")),
      entry("app.auth.private-key-path", System.getProperty("app.auth.private-key-path", "target/certs/jwt.key")),
      entry("app.auth.public-key-path", System.getProperty("app.auth.public-key-path", "target/certs/jwt.pub"))
    );
  }

  @Inject
  protected AccountRepository accountRepository;

  @Inject
  protected ActiveSessionJdbcRepository activeSessionRepository;

  @Inject
  protected CharacterRepository characterRepository;

  @Inject
  protected Argon2PasswordEncoder passwordEncoder;

  @Inject
  protected ClientConfiguration clientConfiguration;

  @Inject
  protected DataSource dataSource;

  private static final AtomicBoolean CLIENT_FORY_WARMED = new AtomicBoolean(false);

  protected QuicClient client;

  @BeforeEach
  protected void setUpBase() throws Exception {
    if (CLIENT_FORY_WARMED.compareAndSet(false, true)) {
      var fory = ForySerializationProvider.get();
      fory.deserialize(fory.serialize(new PingMessage(0L, "warmup")));
      fory.deserialize(fory.serialize(new LoginRequest("warmup", "warmup")));
      fory.deserialize(fory.serialize(new LoginResponse(true, 0L, "warmup", "")));
    }
    seedDatabase();

    this.client = createIsolatedQuicClient();
    client.connect().sync();
  }

  protected QuicClient createIsolatedQuicClient() {
    ClientState state = new ClientState();
    QuicClient qc = new QuicClient(
      clientConfiguration,
      state,
      new LoginResponseHandler(state),
      new CharacterListResponseHandler(state),
      new CreateCharacterResponseHandler(state),
      new PongPacketHandler(state),
      new SelectCharacterResponseHandler(state),
      new ReconnectResponseHandler(state),
      new JoinWorldResponseHandler(state),
      new ZoneTransferNotificationHandler(state),
      new ZoneTransferRejectedNotificationHandler(state),
      new PlayerMovementResponseHandler(state),
      new ZoneStateDeltaHandler(state),
      new GatewayErrorResponseHandler(state)
    );
    qc.registerDefaultHandlers();
    return qc;
  }

  protected void seedDatabase() {
    activeSessionRepository.deleteAll();
    try (Connection conn = dataSource.getConnection();
         PreparedStatement ps = conn.prepareStatement("DELETE FROM player.characters WHERE id NOT IN (1001, 1002, 1003)")) {
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to clean up test characters", e);
    }

    // Account 1: Admin
    if (accountRepository.findByUsername(TEST_USERNAME).isEmpty()) {
      String encodedHash = passwordEncoder.encode(TEST_PASSWORD);
      accountRepository.save(new AccountRecord(
        TEST_ACCOUNT_ID,
        TEST_USERNAME,
        TEST_USERNAME + "@ffxi.internal",
        encodedHash,
        "ACTIVE",
        Instant.now(),
        Instant.now()
      ));
    }

    // Account 2: Player2
    if (accountRepository.findByUsername(TEST_USERNAME_2).isEmpty()) {
      String encodedHash2 = passwordEncoder.encode(TEST_PASSWORD_2);
      accountRepository.save(new AccountRecord(
        TEST_ACCOUNT_ID_2,
        TEST_USERNAME_2,
        TEST_USERNAME_2 + "@ffxi.internal",
        encodedHash2,
        "ACTIVE",
        Instant.now(),
        Instant.now()
      ));
    }

    NationStartingLocation sandoria = NationStartingLocation.SANDORIA;
    NationStartingLocation bastok = NationStartingLocation.BASTOK;

    // Account 1 -> Character 1001: ElvaanKnight in S. San d'Oria (Zone 230)
    characterRepository.save(new CharacterRecord(
      TEST_ACCOUNT_ID, 1001L, 1, "ElvaanKnight",
      (short) 3, (short) 0, (short) 1, (short) 1, (short) 1, sandoria.nationId,
      (short) 1, (short) 45, (short) 0, (short) 0,
      sandoria.zoneId, sandoria.posX, sandoria.posY, sandoria.posZ, sandoria.rotYaw, sandoria.rotPitch,
      sandoria.zoneId, sandoria.posX, sandoria.posY, sandoria.posZ, Instant.now()
    ));

    // Account 2 -> Character 1002: TarutaruMage in S. San d'Oria (Zone 230)
    characterRepository.save(new CharacterRecord(
      TEST_ACCOUNT_ID_2, 1002L, 1, "TarutaruMage",
      (short) 5, (short) 0, (short) 1, (short) 1, (short) 0, NationStartingLocation.WINDURST.nationId,
      (short) 4, (short) 50, (short) 3, (short) 25,
      sandoria.zoneId, sandoria.posX + 2.0f, sandoria.posY, sandoria.posZ, 0.0f, 0.0f,
      sandoria.zoneId, sandoria.posX, sandoria.posY, sandoria.posZ, Instant.now()
    ));

    // Account 1 -> Character 1003: HumeRanger in Bastok Mines (Zone 234, World 2)
    characterRepository.save(new CharacterRecord(
      TEST_ACCOUNT_ID, 1003L, 2, "HumeRanger",
      (short) 1, (short) 0, (short) 1, (short) 1, (short) 1, bastok.nationId,
      (short) 6, (short) 30, (short) 1, (short) 15,
      bastok.zoneId, bastok.posX, bastok.posY, bastok.posZ, bastok.rotYaw, bastok.rotPitch,
      bastok.zoneId, bastok.posX, bastok.posY, bastok.posZ, Instant.now()
    ));
  }

  @AfterEach
  protected void tearDownBase() {
    if (client != null) {
      client.close();
    }
  }
}
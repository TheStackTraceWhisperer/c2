package catalyst.protocol.codec;

import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.lobby.*;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.LoginResponse;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.protocol.login.TokenRefreshRequest;
import catalyst.protocol.login.TokenRefreshResponse;
import catalyst.protocol.world.JoinWorldRequest;
import catalyst.protocol.world.JoinWorldResponse;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import org.apache.fory.Fory;
import org.apache.fory.ThreadSafeFory;
import org.apache.fory.config.CompatibleMode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ForySerializationProvider {

  private static final Map<Integer, Class<?>> REGISTERED_CLASSES;

  static {
    Map<Integer, Class<?>> map = new LinkedHashMap<>();
    // System / Diagnostic DTOs (50 - 99)
    register(map, 50, PingMessage.class);
    register(map, 51, PongMessage.class);
    register(map, 52, GatewayErrorResponse.class);

    // Auth Service (100 - 199)
    register(map, 100, LoginRequest.class);
    register(map, 101, LoginResponse.class);
    register(map, 102, ReconnectRequest.class);
    register(map, 103, ReconnectResponse.class);
    register(map, 104, TokenRefreshRequest.class);
    register(map, 105, TokenRefreshResponse.class);

    // Lobby Service (200 - 299)
    register(map, 200, CharacterListRequest.class);
    register(map, 201, CharacterListResponse.class);
    register(map, 202, CharacterSummary.class);
    register(map, 203, SelectCharacterRequest.class);
    register(map, 204, SelectCharacterResponse.class);
    register(map, 205, CreateCharacterRequest.class);
    register(map, 206, CreateCharacterResponse.class);

    // World Service / Realm Orchestration (300 - 399)
    register(map, 300, JoinWorldRequest.class);
    register(map, 301, JoinWorldResponse.class);
    register(map, 302, ZoneTransferNotification.class);
    register(map, 303, ZoneTransferRejectedNotification.class);
    register(map, 304, WorldWarpRequest.class);

    // Zone Service / Simulation (400 - 499)
    register(map, 400, PlayerMovementRequest.class);
    register(map, 401, PlayerMovementResponse.class);
    register(map, 402, EntitySpawnRecord.class);
    register(map, 403, EntityMovementUpdate.class);
    register(map, 404, ZoneStateDeltaMessage.class);
    register(map, 405, ActorAppearance.class);
    register(map, 406, ActorLookType.class);
    REGISTERED_CLASSES = Collections.unmodifiableMap(map);
  }

  private static final ThreadSafeFory FORY = createWithAdditional(Map.of());

  private static void register(Map<Integer, Class<?>> map, int id, Class<?> clazz) {
    Class<?> existing = map.put(id, clazz);
    if (existing != null) {
      throw new IllegalStateException("Duplicate Fory class ID " + id + ": " + existing.getName() + " vs " + clazz.getName());
    }
  }

  private static ThreadSafeFory newConfiguredFory() {
    return Fory.builder()
      .withXlang(true)
      .withCompatibleMode(CompatibleMode.COMPATIBLE)
      .requireClassRegistration(true)
      .buildThreadSafeFory();
  }

  public static ThreadSafeFory createWithAdditional(Map<Integer, Class<?>> additionalClasses) {
    ThreadSafeFory fory = newConfiguredFory();
    additionalClasses.forEach((id, clazz) -> {
      Class<?> existing = REGISTERED_CLASSES.get(id);
      if (existing != null) {
        throw new IllegalStateException(
          "Fory class ID " + id + " (" + clazz.getName() + ") collides with common class " + existing.getName()
        );
      }
      fory.register(clazz, id);
    });
    REGISTERED_CLASSES.forEach((id, clazz) -> fory.register(clazz, id));
    return fory;
  }

  public static ThreadSafeFory get() {
    return FORY;
  }

  private ForySerializationProvider() {}
}
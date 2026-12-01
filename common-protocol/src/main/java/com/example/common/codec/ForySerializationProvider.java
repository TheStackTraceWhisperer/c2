package com.example.common.codec;

import com.example.common.dto.GatewayErrorResponse;
import com.example.common.dto.PingMessage;
import com.example.common.dto.PongMessage;
import com.example.lobby.dto.*;
import com.example.login.dto.LoginRequest;
import com.example.login.dto.LoginResponse;
import com.example.login.dto.ReconnectRequest;
import com.example.login.dto.ReconnectResponse;
import com.example.world.dto.JoinWorldRequest;
import com.example.world.dto.JoinWorldResponse;
import com.example.world.dto.WorldWarpRequest;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.dto.ZoneTransferRejectedNotification;
import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.example.zone.dto.EntityMovementUpdate;
import com.example.zone.dto.EntitySpawnRecord;
import com.example.zone.dto.PlayerMovementRequest;
import com.example.zone.dto.PlayerMovementResponse;
import com.example.zone.dto.ZoneStateDeltaMessage;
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
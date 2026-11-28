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
import com.example.world.dto.ZoneTransferNotification;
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
    map.put(50, PingMessage.class);
    map.put(51, PongMessage.class);
    map.put(52, GatewayErrorResponse.class);

    // Auth Service (100 - 199)
    map.put(100, LoginRequest.class);
    map.put(101, LoginResponse.class);
    map.put(102, ReconnectRequest.class);
    map.put(103, ReconnectResponse.class);

    // Lobby Service (200 - 299)
    map.put(200, CharacterListRequest.class);
    map.put(201, CharacterListResponse.class);
    map.put(202, CharacterSummary.class);
    map.put(203, SelectCharacterRequest.class);
    map.put(204, SelectCharacterResponse.class);
    map.put(205, CreateCharacterRequest.class);
    map.put(206, CreateCharacterResponse.class);

    // World Service / Realm Orchestration (300 - 399)
    map.put(300, JoinWorldRequest.class);
    map.put(301, JoinWorldResponse.class);
    map.put(302, ZoneTransferNotification.class);

    // Zone Service / Simulation (400 - 499)
    map.put(400, PlayerMovementRequest.class);
    map.put(401, PlayerMovementResponse.class);
    map.put(402, EntitySpawnRecord.class);
    map.put(403, EntityMovementUpdate.class);
    map.put(404, ZoneStateDeltaMessage.class);
    map.put(405, ActorAppearance.class);
    map.put(406, ActorLookType.class);
    REGISTERED_CLASSES = Collections.unmodifiableMap(map);
  }

  private static final ThreadSafeFory FORY = Fory.builder()
    .withXlang(true)
    .withCompatibleMode(CompatibleMode.COMPATIBLE)
    .requireClassRegistration(true)
    .buildThreadSafeFory();

  static {
    registerCommon(FORY);
  }

  public static void registerCommon(ThreadSafeFory fory) {
    REGISTERED_CLASSES.forEach((id, clazz) -> fory.register(clazz, id));
  }

  public static Map<Integer, Class<?>> registeredClasses() {
    return REGISTERED_CLASSES;
  }

  public static ThreadSafeFory get() {
    return FORY;
  }

  private ForySerializationProvider() {}
}
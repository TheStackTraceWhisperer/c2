package com.example.server.codec;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.dto.GatewayErrorResponse;
import com.example.common.dto.PingMessage;
import com.example.common.dto.PongMessage;
import com.example.common.protocol.PacketMessage;
import com.example.lobby.dto.*;
import com.example.login.dto.LoginRequest;
import com.example.login.dto.LoginResponse;
import com.example.login.dto.ReconnectRequest;
import com.example.login.dto.ReconnectResponse;
import com.example.server.protocol.*;
import com.example.world.dto.JoinWorldRequest;
import com.example.world.dto.JoinWorldResponse;
import com.example.world.dto.ZoneTransferNotification;
import com.example.zone.dto.*;
import org.apache.fory.ThreadSafeFory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServerForySyncTest {

  @Test
  @DisplayName("ForySerializationProvider and BackendForySerializationProvider cross-serialize all common DTOs")
  void testCrossSerializationAndIsolation() {
    ThreadSafeFory clientFory = ForySerializationProvider.get();
    ThreadSafeFory backendFory = BackendForySerializationProvider.get();

    CharacterSummary summary = new CharacterSummary(
      1001L, "Hero", 1, (short) 1, (short) 1, 230, 10, (short) 1, (short) 1, (short) 0,
      (short) 5, (short) 2, (short) 1
    );
    ActorAppearance equippedAppearance = ActorAppearance.fromRawNpcLook(
      "equipped", 3, 2,
      4108, 8204, 12300, 16396, 20492, 24576, 28672, 0,
      0, 1, 27, 32
    );
    ActorAppearance standardAppearance = ActorAppearance.forStandardModel(996, 1, 27, 32);
    ActorAppearance chocoboAppearance = ActorAppearance.fromRawNpcLook(
      "chocobo", 0, 34,
      0, 1, 0, 0, 0, 0, 0, 0,
      0, 0, 25, 32
    );
    EntitySpawnRecord spawn = new EntitySpawnRecord(
      1001L, "Hero", (short) 1, (short) 0, 10, 1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f,
      equippedAppearance
    );
    EntityMovementUpdate move = new EntityMovementUpdate(
      1001L, 1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f, 1
    );

    List<Object> dtos = List.of(
      new PingMessage(1L, "p"),
      new PongMessage(1L, "q"),
      new GatewayErrorResponse((short) 1001, (short) 1, (short) 100, "err"),
      new LoginRequest("u", "p"),
      new LoginResponse(true, 1L, "t", ""),
      new ReconnectRequest("t"),
      new ReconnectResponse(true, 1L, 2L, ""),
      new CharacterListRequest(1L, "t"),
      new CharacterListResponse(1L, List.of(summary)),
      summary,
      new SelectCharacterRequest("t", 1L),
      new SelectCharacterResponse(true, 1L, ""),
      new CreateCharacterRequest("t", 1, "Hero", (short) 1, (short) 0, (short) 1, (short) 1, (short) 1, (short) 0, (short) 1),
      new CreateCharacterResponse(true, 1L, ""),
      new JoinWorldRequest("t"),
      new JoinWorldResponse(true, 230, "h", 9000, ""),
      new ZoneTransferNotification(231, "h", 9001, 1f, 2f, 3f),
      new PlayerMovementRequest(1f, 2f, 3f, 0f, 0f, 0f, 0f, 0f, 1, 1L),
      new PlayerMovementResponse(1L, 1f, 2f, 3f, 0f, 0f, 0f, 0f, 0f, 1, 2L, 1L, false),
      ActorLookType.NONE,
      ActorLookType.EQUIPPED,
      ActorLookType.STANDARD,
      ActorLookType.CHOCOBO,
      ActorLookType.AUTOMATON,
      equippedAppearance,
      standardAppearance,
      chocoboAppearance,
      spawn,
      move,
      new ZoneStateDeltaMessage(2L, List.of(spawn), List.of(move), List.of(3L))
    );

    java.util.Set<Class<?>> testedCommonClasses = new java.util.HashSet<>();
    for (Object dto : dtos) {
      testedCommonClasses.add(dto.getClass());
      assertThat(backendFory.deserialize(clientFory.serialize(dto))).isEqualTo(dto);
      assertThat(clientFory.deserialize(backendFory.serialize(dto))).isEqualTo(dto);
    }
    assertThat(testedCommonClasses)
      .as("ServerForySyncTest must cover 100% of ForySerializationProvider registered classes")
      .containsAll(ForySerializationProvider.registeredClasses().values());

    List<Object> backendOnlyDtos = List.of(
      new SetSessionAuthStateControlMessage(true, 10L),
      new SetSessionCharacterControlMessage(1001L),
      new SetSessionWorldControlMessage(1, "127.0.0.1", 9993),
      new SetSessionZoneControlMessage(230, "127.0.0.1", 9995),
      new SessionDisconnectedEvent(1L, 2L, true)
    );
    java.util.Set<Class<?>> testedBackendClasses = new java.util.HashSet<>();
    for (Object ctrl : backendOnlyDtos) {
      testedBackendClasses.add(ctrl.getClass());
      assertThat(backendFory.deserialize(backendFory.serialize(ctrl))).isEqualTo(ctrl);
      assertThatThrownBy(() -> clientFory.serialize(ctrl))
        .as("Client Fory must reject backend-only class %s", ctrl.getClass().getSimpleName())
        .isInstanceOf(RuntimeException.class);
      byte[] wire = backendFory.serialize(ctrl);
      try {
        Object decoded = clientFory.deserialize(wire);
        assertThat(decoded)
          .as("Client Fory must never decode backend-only class %s", ctrl.getClass().getSimpleName())
          .isNotInstanceOf(ctrl.getClass());
      } catch (RuntimeException expected) {
        // Rejected due to requireClassRegistration(true)
      }
    }
    assertThat(testedBackendClasses)
      .containsAll(BackendForySerializationProvider.registeredBackendOnlyClasses().values());
  }
}

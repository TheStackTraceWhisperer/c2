package catalyst.protocol.codec;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.lobby.*;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.login.LoginResponse;
import catalyst.protocol.login.ReconnectRequest;
import catalyst.protocol.login.ReconnectResponse;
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
import org.apache.fory.ThreadSafeFory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ForyRegistryTest {

  @Test
  @DisplayName("Round-Trip Serialization: All common DTOs serialize and deserialize accurately")
  void testCommonDtoRoundTripSerialization() {
    ThreadSafeFory fory = ForySerializationProvider.get();

    CharacterSummary summary = new CharacterSummary(
      1001L, "Hero", 1, (short) 1, (short) 1, 230, 10, (short) 1, (short) 1, (short) 0,
      (short) 4, (short) 2, (short) 2
    );
    ActorAppearance equippedAppearance = ActorAppearance.fromRawNpcLook(
      "equipped", 3, 2,
      4108, 8204, 12300, 16396, 20492, 24576, 28672, 32775,
      0, 1, 27, 32
    );
    ActorAppearance standardAppearance = new ActorAppearance(
      ActorLookType.STANDARD,
      0, 0,
      0, 0, 0, 0, 0, 0, 0, 0,
      996, 1, 1, 27, 32
    );
    ActorAppearance chocoboAppearance = ActorAppearance.fromRawNpcLook(
      "chocobo", 0, 34,
      0, 1, 0, 0, 0, 0, 0, 0,
      0, 0, 25, 32
    );
    EntitySpawnRecord spawnWithAppearance = new EntitySpawnRecord(
      1001L, "Ceraule", (short) 1, (short) 0, 10,
      1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f,
      equippedAppearance
    );

    List<Object> sampleMessages = List.of(
      new PingMessage(123456789L, "ping-payload"),
      new PongMessage(123456789L, "pong-payload"),
      new GatewayErrorResponse((short) 1001, (short) 2, (short) 200, "Unauthenticated request"),
      new LoginRequest("user1", "pass1"),
      new LoginResponse(true, 10L, "token-abc", "Welcome"),
      new ReconnectRequest("token-abc"),
      new ReconnectResponse(true, 10L, 100L, "reconnected"),
      new CharacterListRequest(10L, "token-abc"),
      new CharacterListResponse(10L, List.of(summary)),
      summary,
      new SelectCharacterRequest("token-abc", 1001L),
      new SelectCharacterResponse(true, 1001L, "ok"),
      new CreateCharacterRequest("token-abc", 1, "NewHero", (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 1, (short) 1),
      new CreateCharacterResponse(true, 1002L, "Character created"),
      new JoinWorldRequest("token-abc"),
      new JoinWorldResponse(true, 230, "zone-host", 9001, "welcome to zone"),
      new ZoneTransferNotification(231, "zone-host-2", 9002, 10.0f, 20.0f, 30.0f, 180.0f, 0.0f, 1000),
      new ZoneTransferRejectedNotification(232, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "Zone offline"),
      new WorldWarpRequest(231),
      new PlayerMovementRequest(1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f, 1, 100L),
      new PlayerMovementResponse(1001L, 1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f, 1, 500L, 100L, true),
      ActorLookType.NONE,
      ActorLookType.EQUIPPED,
      ActorLookType.STANDARD,
      ActorLookType.CHOCOBO,
      ActorLookType.AUTOMATON,
      equippedAppearance,
      standardAppearance,
      chocoboAppearance,
      spawnWithAppearance,
      new EntityMovementUpdate(1001L, 1.0f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f, 1),
      new ZoneStateDeltaMessage(
        500L,
        List.of(
          spawnWithAppearance,
          new EntitySpawnRecord(1002L, "Well", (short) 0, (short) 0, 1, 4.0f, 0.0f, 5.0f, 0f, 0f, 0f, 0f, 0f, standardAppearance),
          new EntitySpawnRecord(1003L, "Chocobo", (short) 0, (short) 0, 1, 6.0f, 0.0f, 7.0f, 0f, 0f, 0f, 0f, 0f, chocoboAppearance)
        ),
        List.of(new EntityMovementUpdate(1001L, 1.5f, 2.0f, 3.0f, 0.1f, 0.2f, 0.3f, 90.0f, 0.0f, 1)),
        List.of(1002L)
      )
    );

    for (Object original : sampleMessages) {
      byte[] bytes = fory.serialize(original);
      assertThat(bytes).as("Serialized bytes for %s should not be empty", original.getClass().getSimpleName()).isNotEmpty();

      Object deserialized = fory.deserialize(bytes);
      assertThat(deserialized).as("Deserialized object should equal original for %s", original.getClass().getSimpleName())
        .isEqualTo(original);

      if (original instanceof PacketMessage packet) {
        assertThat(packet.messageId()).as("PacketMessage %s messageId should be positive", original.getClass().getSimpleName()).isGreaterThan((short) 0);
      }
    }
  }

  @Test
  @DisplayName("ActorAppearance.fromRawNpcLook strips 0x0FFF slot prefixes and resolves chocobo faceId->raceId")
  void testActorAppearanceEquippedAndChocobo() {
    // Equipped: Ceraule slot words with 4-bit prefixes (0x100C..0x7000)
    ActorAppearance equipped = ActorAppearance.fromRawNpcLook(
      " equipped ", 3, 2,
      4108, 8204, 12300, 16396, 20492, 24576, 28672, 32785,
      999, 1, 27, 32
    );
    assertThat(equipped.lookType()).isEqualTo(ActorLookType.EQUIPPED);
    assertThat(equipped.raceId()).isEqualTo(3);
    assertThat(equipped.faceId()).isEqualTo(2);
    assertThat(equipped.head()).isEqualTo(12);
    assertThat(equipped.body()).isEqualTo(12);
    assertThat(equipped.hands()).isEqualTo(12);
    assertThat(equipped.legs()).isEqualTo(12);
    assertThat(equipped.feet()).isEqualTo(12);
    assertThat(equipped.mainWeapon()).isZero();
    assertThat(equipped.subShield()).isZero();
    assertThat(equipped.ranged()).isEqualTo(17);
    assertThat(equipped.modelId()).isZero();
    assertThat(equipped.size()).isEqualTo(1);
    assertThat(equipped.animationSub()).isEqualTo(1);
    assertThat(equipped.entityFlags()).isEqualTo(27);
    assertThat(equipped.namePrefix()).isEqualTo(32);

    // Chocobo: V2__npc_list.sql stores chocobo race (32..36) in faceId with raceId=0
    ActorAppearance chocoboFromFace = ActorAppearance.fromRawNpcLook(
      "CHOCOBO", 0, 34,
      0x1002, 0x2003, 0x3004, 0x4005, 0x5006, 0x6007, 0x7008, 0x8009,
      55, 2, 25, 32
    );
    assertThat(chocoboFromFace.lookType()).isEqualTo(ActorLookType.CHOCOBO);
    assertThat(chocoboFromFace.raceId()).isEqualTo(34);
    assertThat(chocoboFromFace.faceId()).isZero();
    assertThat(chocoboFromFace.head()).isEqualTo(2);
    assertThat(chocoboFromFace.body()).isEqualTo(3);
    assertThat(chocoboFromFace.hands()).isEqualTo(4);
    assertThat(chocoboFromFace.legs()).isEqualTo(5);
    assertThat(chocoboFromFace.feet()).isEqualTo(6);
    assertThat(chocoboFromFace.mainWeapon()).isZero();
    assertThat(chocoboFromFace.subShield()).isZero();
    assertThat(chocoboFromFace.ranged()).isZero();
    assertThat(chocoboFromFace.modelId()).isZero();
    assertThat(chocoboFromFace.size()).isEqualTo(1);
  }

  @Test
  @DisplayName("ActorAppearance handles chocobo fallback, standard/automaton modelIds, and NONE normalization")
  void testActorAppearanceFallbackStandardAutomatonAndNone() {
    // Chocobo fallback to 32 when neither raceId nor faceId is in 32..36
    ActorAppearance chocoboFallback = ActorAppearance.fromRawNpcLook(
      "chocobo", 0, 0,
      0, 0, 0, 0, 0, 0, 0, 0,
      0, 0, 0, 0
    );
    assertThat(chocoboFallback.raceId()).isEqualTo(32);
    assertThat(chocoboFallback.faceId()).isZero();

    // Standard & Automaton zero race/face/slots and keep modelId
    ActorAppearance standard = ActorAppearance.fromRawNpcLook(
      "standard", 3, 2,
      4108, 8204, 12300, 16396, 20492, 24576, 28672, 0,
      996, 1, 27, 32
    );
    assertThat(standard).isEqualTo(new ActorAppearance(
      ActorLookType.STANDARD,
      0, 0,
      0, 0, 0, 0, 0, 0, 0, 0,
      996, 1, 1, 27, 32
    ));

    ActorAppearance automaton = ActorAppearance.fromRawNpcLook(
      "automaton", 3, 2,
      4108, 8204, 0, 0, 0, 0, 0, 0,
      1977, 0, 27, 32
    );
    assertThat(automaton.lookType()).isEqualTo(ActorLookType.AUTOMATON);
    assertThat(automaton.modelId()).isEqualTo(1977);
    assertThat(automaton.raceId()).isZero();
    assertThat(automaton.head()).isZero();

    // Unknown / blank / null look type -> NONE
    assertThat(ActorAppearance.fromRawNpcLook(null, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1))
      .isEqualTo(ActorAppearance.NONE);
    assertThat(ActorAppearance.fromRawNpcLook("door", 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1))
      .isEqualTo(ActorAppearance.NONE);
    assertThat(ActorLookType.fromDbValue("   ")).isEqualTo(ActorLookType.NONE);

    // Null lookType / null appearance normalization in compact constructors
    ActorAppearance nullNormalized = new ActorAppearance(null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0);
    assertThat(nullNormalized.lookType()).isEqualTo(ActorLookType.NONE);

    EntitySpawnRecord nullAppearanceSpawn = new EntitySpawnRecord(1L, "NullApp", (short) 1, (short) 0, 1, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, null);
    assertThat(nullAppearanceSpawn.appearance()).isEqualTo(ActorAppearance.NONE);
  }

  @Test
  @DisplayName("Security: ForySerializationProvider requires explicit class registration")
  void testRequireClassRegistration() {
    ThreadSafeFory fory = ForySerializationProvider.get();
    record UnregisteredClientDto(String secret) {}

    assertThatThrownBy(() -> fory.serialize(new UnregisteredClientDto("x")))
      .isInstanceOf(RuntimeException.class);
  }
}

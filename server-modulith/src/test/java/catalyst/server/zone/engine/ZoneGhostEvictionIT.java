package catalyst.server.zone.engine;

import catalyst.domain.character.MovementFlags;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.support.TestEmbeddedChannelUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Tag("requires-docker")
class ZoneGhostEvictionIT extends ZoneSimulationEngineITBase {

  @Test
  @DisplayName("Stale session disconnect does not evict a character that reconnected with a newer sessionId")
  void testStaleSessionDisconnectDoesNotEvictReconnectedPlayer() {
    CharacterRecord player = seedCharacter(defaultAccount.id(), 1, "GhostSafeHero", TEST_ZONE_ID, 0f, 0f, 0f);
    engine.start();

    try (var oldHarness = TestEmbeddedChannelUtil.createHarness();
         var newHarness = TestEmbeddedChannelUtil.createHarness()) {
      registerPlayerViaMovement(engine, oldHarness, 100L, player);

      // Character reconnects on new gateway session 200L before old session 100L disconnect event arrives
      engine.enqueueMovement(
          newHarness.ctx(), 200L, player.characterId(),
          new PlayerMovementRequest(1.0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 2L));

      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        newHarness.drain();
        assertThat(newHarness.outbound()).isNotEmpty();
      });

      // Late disconnect arrives for stale session 100L
      engine.removeEntityBySession(100L, false);
      newHarness.outbound().clear();

      // Player on session 200L remains active and continues receiving movement responses
      engine.enqueueMovement(
          newHarness.ctx(), 200L, player.characterId(),
          new PlayerMovementRequest(1.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, MovementFlags.FORWARD, 3L));

      await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
        newHarness.drain();
        assertThat(newHarness.outbound()).isNotEmpty();
      });
    }
  }
}

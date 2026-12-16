package catalyst.server.zone.engine;

import catalyst.server.entity.NpcRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NpcSpawnFilterTest {

  @Test
  @DisplayName("Valid equipped, standard, chocobo, and automaton NPC records pass shouldSpawn (including animation_sub=1)")
  void testValidSpawnableNpcTypes() {
    NpcRecord equippedGuard = createNpc(
        17719297L, "Ceraule", -86.077f, 1.999f, -34.793f,
        230, "normal", (short) 1, "equipped", 0);
    NpcRecord standardAldo = createNpc(
        17780743L, "Aldo", 21.049f, 3.899f, -61.530f,
        245, "normal", (short) 0, "standard", 78);
    NpcRecord standardWell = createNpc(
        17719481L, "Well", -25.189f, -2.000f, 39.299f,
        230, "normal", (short) 1, "standard", 996);
    NpcRecord chocobo = createNpc(
        17719401L, "Chocobo", 9.956f, -3.000f, -110.892f,
        230, "normal", (short) 1, "chocobo", 0);
    NpcRecord automaton = createNpc(
        17799901L, "Automaton", 5.0f, 0.0f, 5.0f,
        245, "NORMAL", (short) 0, "AUTOMATON", 900);

    assertThat(NpcSpawnFilter.shouldSpawn(equippedGuard)).isTrue();
    assertThat(NpcSpawnFilter.shouldSpawn(standardAldo)).isTrue();
    assertThat(NpcSpawnFilter.shouldSpawn(standardWell)).isTrue();
    assertThat(NpcSpawnFilter.shouldSpawn(chocobo)).isTrue();
    assertThat(NpcSpawnFilter.shouldSpawn(automaton)).isTrue();
  }

  @Test
  @DisplayName("Null record and non-normal status values (cutscene_only, status_4, status_5, null) are rejected")
  void testRejectsNullAndNonNormalStatus() {
    assertThat(NpcSpawnFilter.shouldSpawn(null)).isFalse();

    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        1L, "CutsceneActor", 10f, 0f, 10f, 230, "cutscene_only", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        2L, "Status4Actor", 10f, 0f, 10f, 245, "status_4", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        3L, "Status5Actor", 10f, 0f, 10f, 245, "status_5", (short) 0, "standard", 100))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        5L, "DisappearActor", 10f, 0f, 10f, 230, "disappear", (short) 0, "standard", 66))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        4L, "NullStatusActor", 10f, 0f, 10f, 230, null, (short) 0, "equipped", 0))).isFalse();
  }

  @Test
  @DisplayName("Invalid lookType values (door, ship, null, unknown) and standard/automaton with modelId <= 0 are rejected")
  void testRejectsInvalidLookTypesAndZeroModelStandardOrAutomaton() {
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        10L, "_6r0", 12.0f, 0.0f, 15.0f, 230, "normal", (short) 0, "door", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        11L, "Airship_Triggers", 0.0f, 0.0f, 0.0f, 245, "normal", (short) 0, "ship", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        12L, "NullLookNpc", 1.0f, 0.0f, 1.0f, 230, "normal", (short) 0, null, 100))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        13L, "UnknownLookNpc", 1.0f, 0.0f, 1.0f, 230, "normal", (short) 0, "item_object", 100))).isFalse();

    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        14L, "ZeroModelStandard", 1.0f, 0.0f, 1.0f, 230, "normal", (short) 0, "standard", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        15L, "NegativeModelStandard", 1.0f, 0.0f, 1.0f, 230, "normal", (short) 0, "standard", -1))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        16L, "ZeroModelAutomaton", 1.0f, 0.0f, 1.0f, 230, "normal", (short) 0, "automaton", 0))).isFalse();
  }

  @Test
  @DisplayName("Null, empty, whitespace, and 'blank' names (case-insensitive) are rejected")
  void testRejectsBlankAndMissingNames() {
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        20L, "blank", 0.0f, 0.0f, 0.0f, 230, "normal", (short) 0, "standard", 963))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        21L, "  BLANK  ", 0.0f, 0.0f, 0.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        22L, "", 1.0f, 1.0f, 1.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        23L, "   ", 1.0f, 1.0f, 1.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        24L, null, 1.0f, 1.0f, 1.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
  }

  @Test
  @DisplayName("Non-finite coordinates (NaN or Infinity) are rejected")
  void testRejectsNonFiniteCoordinates() {
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        30L, "NanX", Float.NaN, 1.0f, 1.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        31L, "InfY", 1.0f, Float.POSITIVE_INFINITY, 1.0f, 230, "normal", (short) 0, "equipped", 0))).isFalse();
    assertThat(NpcSpawnFilter.shouldSpawn(createNpc(
        32L, "NegInfZ", 1.0f, 1.0f, Float.NEGATIVE_INFINITY, 230, "normal", (short) 0, "equipped", 0))).isFalse();
  }

  private static NpcRecord createNpc(
      long id,
      String name,
      float posX,
      float posY,
      float posZ,
      int zoneId,
      String status,
      short animationSub,
      String lookType,
      int modelId) {
    return new NpcRecord(
        id, name, posX, posY, posZ, (short) 64,
        zoneId, status, 27, animationSub, (short) 32, (short) 1,
        lookType, (short) 1, (short) 1,
        0, 0, 0, 0, 0, 0, 0, 0, modelId, true);
  }
}

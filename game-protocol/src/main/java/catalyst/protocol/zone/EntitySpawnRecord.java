package catalyst.protocol.zone;

import catalyst.domain.character.ActorAppearance;

public record EntitySpawnRecord(
  long characterId,
  String name,
  short mainJobId,
  short subJobId,
  int level,
  float x, float y, float z,
  float vx, float vy, float vz,
  float yaw, float pitch,
  ActorAppearance appearance
) {
  public EntitySpawnRecord {
    if (appearance == null) {
      appearance = ActorAppearance.NONE;
    }
  }
}
package catalyst.protocol.lobby;

public record CharacterSummary(
  long characterId,
  String name,
  int worldId,
  short raceId,
  short gender,
  int zoneId,
  int level,
  short nationId,
  short mainJobId,
  short subJobId,
  short faceId,
  short hairId,
  short sizeId
) {
}
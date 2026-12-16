package catalyst.protocol.lobby;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record SelectCharacterRequest(
  String authToken,
  long characterId
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.LOBBY; }
  @Override public short messageId() { return MessageType.SELECT_CHARACTER_REQUEST; }
}
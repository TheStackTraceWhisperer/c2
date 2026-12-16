package catalyst.protocol.lobby;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record SelectCharacterResponse(boolean success, long characterId, String errorMessage) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.LOBBY; }
  @Override public short messageId() { return MessageType.SELECT_CHARACTER_RESPONSE; }
}
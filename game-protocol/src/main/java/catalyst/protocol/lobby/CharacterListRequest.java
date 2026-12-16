package catalyst.protocol.lobby;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record CharacterListRequest(long accountId, String authToken) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.LOBBY; }
  @Override public short messageId() { return MessageType.CHARACTER_LIST_REQUEST; }
}
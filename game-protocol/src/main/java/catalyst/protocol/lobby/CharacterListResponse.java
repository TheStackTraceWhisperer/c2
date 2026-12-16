package catalyst.protocol.lobby;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

import java.util.List;

public record CharacterListResponse(long accountId, List<CharacterSummary> characters) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.LOBBY; }
  @Override public short messageId() { return MessageType.CHARACTER_LIST_RESPONSE; }
}
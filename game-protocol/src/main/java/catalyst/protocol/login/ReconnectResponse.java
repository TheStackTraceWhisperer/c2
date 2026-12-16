package catalyst.protocol.login;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record ReconnectResponse(
  boolean success,
  long accountId,
  long characterId,
  String errorMessage
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.AUTH; }
  @Override public short messageId() { return MessageType.RECONNECT_RESPONSE; }
}
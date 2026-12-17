package catalyst.protocol.login;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record TokenRefreshResponse(
  boolean success,
  String token,
  long expiresAtEpochMs,
  String errorMessage
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.AUTH; }
  @Override public short messageId() { return MessageType.TOKEN_REFRESH_RESPONSE; }
}

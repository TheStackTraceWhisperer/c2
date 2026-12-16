package catalyst.protocol.login;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record LoginRequest(String username, String password) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.AUTH; }
  @Override public short messageId() { return MessageType.LOGIN_REQUEST; }
}
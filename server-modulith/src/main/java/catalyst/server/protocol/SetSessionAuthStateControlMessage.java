package catalyst.server.protocol;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record SetSessionAuthStateControlMessage(boolean authenticated, long accountId) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.GATEWAY; }
  @Override public short messageId() { return MessageType.CTRL_SET_AUTH_STATE; }
}
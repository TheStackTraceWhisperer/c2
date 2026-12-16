package catalyst.server.protocol;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record ZoneTransferAbortedControlMessage(
  int sourceZoneId,
  int targetZoneId,
  String reason
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.GATEWAY; }
  @Override public short messageId() { return MessageType.CTRL_ZONE_TRANSFER_ABORTED; }
}

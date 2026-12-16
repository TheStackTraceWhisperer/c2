package catalyst.server.protocol;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record ZoneTransferRequestControlMessage(
  int sourceZoneId,
  int targetZoneId,
  float destX,
  float destY,
  float destZ,
  float destYaw,
  float destPitch,
  int fadeDurationMs
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.GATEWAY; }
  @Override public short messageId() { return MessageType.CTRL_ZONE_TRANSFER_REQUEST; }
}

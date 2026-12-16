package catalyst.protocol.world;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record JoinWorldResponse(
  boolean success,
  int initialZoneId,
  String zoneHost,
  int zonePort,
  String errorMessage
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.WORLD; }
  @Override public short messageId() { return MessageType.JOIN_WORLD_RESPONSE; }
}
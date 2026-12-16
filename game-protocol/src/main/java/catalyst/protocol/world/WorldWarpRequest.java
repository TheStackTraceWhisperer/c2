package catalyst.protocol.world;

import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;

public record WorldWarpRequest(
  int targetZoneId
) implements PacketMessage {
  @Override public short serviceId() { return ServiceType.WORLD; }
  @Override public short messageId() { return MessageType.WORLD_WARP_REQUEST; }
}

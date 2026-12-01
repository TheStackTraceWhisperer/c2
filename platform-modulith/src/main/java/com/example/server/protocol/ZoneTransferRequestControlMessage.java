package com.example.server.protocol;

import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;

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

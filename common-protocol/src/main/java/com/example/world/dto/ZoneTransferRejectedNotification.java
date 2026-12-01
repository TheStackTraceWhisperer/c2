package com.example.world.dto;

import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;

public record ZoneTransferRejectedNotification(
  int targetZoneId,
  short reasonCode,
  String message
) implements PacketMessage {
  public static final short ZONE_UNAVAILABLE = 1;
  public static final short TARGET_ZONE_UNREACHABLE = 2;
  public static final short INTERNAL_ERROR = 3;
  public static final short INVALID_SESSION = 4;

  @Override public short serviceId() { return ServiceType.WORLD; }
  @Override public short messageId() { return MessageType.ZONE_TRANSFER_REJECTED; }
}

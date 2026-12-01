package com.example.server.protocol;

import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;

public record SetSessionZoneControlMessage(
  int sourceZoneId,
  int zoneId,
  String host,
  int port,
  float destX,
  float destY,
  float destZ,
  float destYaw,
  float destPitch,
  int fadeDurationMs,
  boolean notifyClient
) implements PacketMessage {
  public SetSessionZoneControlMessage(int zoneId, String host, int port) {
    this(0, zoneId, host, port, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1000, false);
  }

  @Override public short serviceId() { return ServiceType.GATEWAY; }
  @Override public short messageId() { return MessageType.CTRL_SET_ZONE; }
}
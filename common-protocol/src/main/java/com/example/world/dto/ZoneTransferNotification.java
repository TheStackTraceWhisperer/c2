package com.example.world.dto;

import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;

public record ZoneTransferNotification(
  int targetZoneId,
  String zoneHost,
  int zonePort,
  float spawnX,
  float spawnY,
  float spawnZ,
  float spawnYaw,
  float spawnPitch,
  int fadeDurationMs
) implements PacketMessage {
  public static final int DEFAULT_FADE_DURATION_MS = 1000;

  public ZoneTransferNotification(
    int targetZoneId,
    String zoneHost,
    int zonePort,
    float spawnX,
    float spawnY,
    float spawnZ
  ) {
    this(targetZoneId, zoneHost, zonePort, spawnX, spawnY, spawnZ, 0.0f, 0.0f, DEFAULT_FADE_DURATION_MS);
  }

  @Override public short serviceId() { return ServiceType.WORLD; }
  @Override public short messageId() { return MessageType.ZONE_TRANSFER_NOTIFICATION; }
}
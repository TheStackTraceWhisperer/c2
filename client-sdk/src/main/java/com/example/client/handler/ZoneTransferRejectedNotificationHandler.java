package com.example.client.handler;

import com.example.client.state.ClientState;
import com.example.common.handler.PacketHandler;
import com.example.world.dto.ZoneTransferRejectedNotification;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class ZoneTransferRejectedNotificationHandler implements PacketHandler<ZoneTransferRejectedNotification> {

  private final ClientState clientState;

  @Override
  public void handle(ChannelHandlerContext ctx, ZoneTransferRejectedNotification packet) {
    log.warn("[CLIENT-HANDLER] ZoneTransferRejectedNotification received: targetZoneId={}, reasonCode={}, message='{}'",
      packet.targetZoneId(), packet.reasonCode(), packet.message());

    String message = (packet.message() != null && !packet.message().isBlank())
      ? packet.message()
      : "Target zone #" + packet.targetZoneId() + " is unavailable";
    clientState.setLastErrorMessage(message);
  }
}

package com.example.gateway.handler;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.protocol.ClientEnvelope;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;
import com.example.gateway.BackendConnectionManager.EndpointKey;
import com.example.gateway.session.ClientSession;
import com.example.server.codec.BackendForySerializationProvider;
import com.example.server.protocol.BackendEnvelope;
import com.example.server.protocol.EndpointTarget;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.protocol.ZoneTransferAbortedControlMessage;
import com.example.server.protocol.ZoneTransferFailedControlMessage;
import com.example.server.protocol.ZoneTransferRequestControlMessage;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.dto.ZoneTransferRejectedNotification;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import lombok.extern.slf4j.Slf4j;

/**
 * Encapsulates wire framing, control-plane emission, and failure rollback messaging
 * for gateway zone transfer handoffs.
 */
@Slf4j
public class GatewayTransferControlMessenger {

  public void handlePreConnectFailure(
      ChannelHandlerContext worldCtx,
      ClientSession session,
      EndpointTarget oldEndpoint,
      SetSessionZoneControlMessage msg,
      String reason) {
    // 1. Keep oldZoneStream and session routing untouched!
    // 2. Notify World to roll back DB & session registry & evict ZoneRegistry cache
    if (worldCtx != null && worldCtx.channel() != null && worldCtx.channel().isActive()) {
      sendBackendControl(
        worldCtx.channel(),
        session,
        new ZoneTransferFailedControlMessage(msg.sourceZoneId(), msg.zoneId(), reason),
        false
      );
    }

    // 3. Notify Old Zone to clear transferPending, push player outside OBB, reconcile, and set cooldown
    if (oldEndpoint != null) {
      EndpointKey oldKey = new EndpointKey(ServiceType.ZONE, oldEndpoint.host(), oldEndpoint.port());
      Channel oldStream = session.getBackendStreams().get(oldKey);
      if (oldStream != null && oldStream.isActive()) {
        sendBackendControl(
          oldStream,
          session,
          new ZoneTransferAbortedControlMessage(msg.sourceZoneId(), msg.zoneId(), reason),
          false
        );
      }
    }

    // 4. Notify Client with non-fatal rejection banner
    sendToClient(
      session.getClientStreamChannel(),
      new ZoneTransferRejectedNotification(
        msg.zoneId(),
        ZoneTransferRejectedNotification.TARGET_ZONE_UNREACHABLE,
        "Zone #" + msg.zoneId() + " is currently unreachable"
      )
    );
  }

  public void abortTransferWorldUnavailable(
      ChannelHandlerContext oldZoneCtx,
      ClientSession session,
      ZoneTransferRequestControlMessage msg) {
    log.warn("[GATEWAY-CTRL] WORLD stream unavailable for Session #{}; aborting zone transfer #{} -> #{}",
      session.getSessionId(), msg.sourceZoneId(), msg.targetZoneId());
    if (oldZoneCtx != null && oldZoneCtx.channel() != null && oldZoneCtx.channel().isActive()) {
      sendBackendControl(
        oldZoneCtx.channel(),
        session,
        new ZoneTransferAbortedControlMessage(msg.sourceZoneId(), msg.targetZoneId(), "World server unavailable"),
        false
      );
    }
    sendToClient(
      session.getClientStreamChannel(),
      new ZoneTransferRejectedNotification(
        msg.targetZoneId(),
        ZoneTransferRejectedNotification.ZONE_UNAVAILABLE,
        "World coordinator is unavailable"
      )
    );
  }

  public void closeOldZoneStream(ClientSession session, EndpointTarget oldEndpoint) {
    if (session == null || oldEndpoint == null) {
      return;
    }
    EndpointKey oldKey = new EndpointKey(ServiceType.ZONE, oldEndpoint.host(), oldEndpoint.port());
    Channel oldStream = session.getBackendStreams().remove(oldKey);
    if (oldStream != null && oldStream.isActive()) {
      SessionDisconnectedEvent disconnectEvent =
        new SessionDisconnectedEvent(session.getSessionId(), System.currentTimeMillis(), true);
      sendBackendControl(oldStream, session, ServiceType.ZONE, disconnectEvent, true);
    }
  }

  public void sendZoneTransferNotification(ClientSession session, SetSessionZoneControlMessage msg) {
    sendToClient(
      session.getClientStreamChannel(),
      new ZoneTransferNotification(
        msg.zoneId(),
        msg.host(),
        msg.port(),
        msg.destX(),
        msg.destY(),
        msg.destZ(),
        msg.destYaw(),
        msg.destPitch(),
        msg.fadeDurationMs()
      )
    );
  }

  public void sendBackendControl(
      Channel stream,
      ClientSession session,
      PacketMessage msg,
      boolean closeAfterWrite) {
    sendBackendControl(stream, session, msg.serviceId(), msg, closeAfterWrite);
  }

  public void sendBackendControl(
      Channel stream,
      ClientSession session,
      short serviceId,
      PacketMessage msg,
      boolean closeAfterWrite) {
    if (stream == null || !stream.isActive()) {
      return;
    }
    byte[] bytes = BackendForySerializationProvider.get().serialize(msg);
    ByteBuf payload = stream.alloc().buffer(bytes.length).writeBytes(bytes);
    BackendEnvelope envelope = new BackendEnvelope(
      session.getSessionId(),
      session.getCharacterId(),
      serviceId,
      msg.messageId(),
      payload
    );
    stream.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
      if (!f.isSuccess()) {
        log.warn("[GATEWAY-CTRL] Failed to send {} for Session #{}: {}",
          msg.getClass().getSimpleName(), session.getSessionId(),
          f.cause() != null ? f.cause().getMessage() : "unknown");
      }
      if (closeAfterWrite) {
        stream.close();
      }
    });
  }

  public void sendToClient(Channel clientStream, PacketMessage msg) {
    if (clientStream == null || !clientStream.isActive()) {
      return;
    }
    byte[] bytes = ForySerializationProvider.get().serialize(msg);
    ByteBuf payload = clientStream.alloc().buffer(bytes.length).writeBytes(bytes);
    ClientEnvelope envelope = new ClientEnvelope(msg.serviceId(), msg.messageId(), payload);
    clientStream.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
      if (!f.isSuccess()) {
        log.warn("[GATEWAY-CTRL] Failed to send {} to client: {}",
          msg.getClass().getSimpleName(), f.cause() != null ? f.cause().getMessage() : "unknown");
      }
    });
  }
}

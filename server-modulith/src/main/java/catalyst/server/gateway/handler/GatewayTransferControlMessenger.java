package catalyst.server.gateway.handler;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelope;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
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
      GatewayClientSession session,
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
      GatewayClientSession session,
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

  public void closeOldZoneStream(GatewayClientSession session, EndpointTarget oldEndpoint) {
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

  public void sendZoneTransferNotification(GatewayClientSession session, SetSessionZoneControlMessage msg) {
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
      GatewayClientSession session,
      PacketMessage msg,
      boolean closeAfterWrite) {
    sendBackendControl(stream, session, msg.serviceId(), msg, closeAfterWrite);
  }

  public void sendBackendControl(
      Channel stream,
      GatewayClientSession session,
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

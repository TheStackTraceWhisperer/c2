package com.example.gateway.handler;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.handler.PacketHandler;
import com.example.common.protocol.ClientEnvelope;
import com.example.common.protocol.MessageType;
import com.example.common.protocol.PacketMessage;
import com.example.common.protocol.ServiceType;
import com.example.gateway.BackendConnectionManager;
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
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.util.concurrent.Future;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionZoneHandler implements PacketHandler<SetSessionZoneControlMessage> {

  private final BackendConnectionManager connectionManager;

  @Inject
  public SetSessionZoneHandler(BackendConnectionManager connectionManager) {
    this.connectionManager = connectionManager;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionZoneControlMessage msg) {
    ClientSession session = resolveSession(ctx);
    if (session == null) {
      return;
    }

    EndpointTarget oldEndpoint = session.getZoneEndpoint();
    EndpointTarget newEndpoint = new EndpointTarget(msg.host(), msg.port());
    int previousZoneId = session.getCurrentZoneId();

    log.info("[GATEWAY-CTRL] Zone routing update for Session #{}: Zone #{} -> Zone #{} ({}:{}, notifyClient={})",
      session.getSessionId(), previousZoneId, msg.zoneId(), msg.host(), msg.port(), msg.notifyClient());

    // Same-endpoint guard: keep active zone stream without tearing it down
    if (oldEndpoint != null && oldEndpoint.equals(newEndpoint)) {
      session.swapZone(msg.zoneId(), newEndpoint);
      if (msg.notifyClient()) {
        sendZoneTransferNotification(session, msg);
      }
      return;
    }

    // Initial world join (no live transfer notification needed) — swap atomically and close any stale stream
    if (!msg.notifyClient()) {
      session.swapZone(msg.zoneId(), newEndpoint);
      closeOldZoneStream(session, oldEndpoint);
      return;
    }

    // Authoritative transfer: pre-connect to target zone pod BEFORE touching oldZoneStream or swapping routing
    if (connectionManager == null || ctx == null || ctx.channel() == null || ctx.channel().eventLoop() == null) {
      handlePreConnectFailure(ctx, session, oldEndpoint, msg, "Gateway connection manager unavailable");
      return;
    }

    connectionManager.getConnection(ServiceType.ZONE, newEndpoint.host(), newEndpoint.port(), ctx.channel().eventLoop())
      .addListener((Future<QuicChannel> connFuture) -> {
        if (!connFuture.isSuccess()) {
          String causeMsg = connFuture.cause() != null ? connFuture.cause().getMessage() : "connection refused";
          log.warn("[GATEWAY-CTRL] Pre-connect failed for Session #{} -> Zone #{} ({}:{}): {}",
            session.getSessionId(), msg.zoneId(), newEndpoint.host(), newEndpoint.port(), causeMsg);
          handlePreConnectFailure(ctx, session, oldEndpoint, msg, causeMsg);
          return;
        }

        // Pre-connect succeeded: atomically swap session zone target BEFORE closing oldZoneStream
        ClientSession.ZoneRoutingState prevState = session.swapZone(msg.zoneId(), newEndpoint);
        if (prevState.endpoint() != null && !prevState.endpoint().equals(newEndpoint)) {
          closeOldZoneStream(session, prevState.endpoint());
        }
        sendZoneTransferNotification(session, msg);
      });
  }

  /**
   * Relays ZoneTransferRequestControlMessage from an Old Zone stream to the session's active WORLD stream.
   */
  public void handleTransferRequest(ChannelHandlerContext ctx, ZoneTransferRequestControlMessage msg) {
    ClientSession session = resolveSession(ctx);
    if (session == null) {
      return;
    }

    EndpointTarget worldEndpoint = session.getWorldEndpoint();
    Channel worldStream = (worldEndpoint != null)
      ? session.getBackendStreams().get(
          new BackendConnectionManager.EndpointKey(ServiceType.WORLD, worldEndpoint.host(), worldEndpoint.port()))
      : null;

    if (worldStream != null && worldStream.isActive()) {
      log.info("[GATEWAY-CTRL] Relaying ZoneTransferRequest for Session #{} (Zone #{} -> #{}) to WORLD",
        session.getSessionId(), msg.sourceZoneId(), msg.targetZoneId());
      sendBackendControl(worldStream, session, msg, false);
      return;
    }

    log.warn("[GATEWAY-CTRL] WORLD stream unavailable for Session #{}; aborting zone transfer #{} -> #{}",
      session.getSessionId(), msg.sourceZoneId(), msg.targetZoneId());
    if (ctx != null && ctx.channel() != null && ctx.channel().isActive()) {
      sendBackendControl(
        ctx.channel(),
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

  /**
   * Relays ZoneTransferAbortedControlMessage from WORLD to the session's active Old Zone stream.
   */
  public void handleTransferAborted(ChannelHandlerContext ctx, ZoneTransferAbortedControlMessage msg) {
    ClientSession session = resolveSession(ctx);
    if (session == null) {
      return;
    }

    EndpointTarget zoneEndpoint = session.getZoneEndpoint();
    Channel zoneStream = (zoneEndpoint != null)
      ? session.getBackendStreams().get(
          new BackendConnectionManager.EndpointKey(ServiceType.ZONE, zoneEndpoint.host(), zoneEndpoint.port()))
      : null;

    if (zoneStream != null && zoneStream.isActive()) {
      log.info("[GATEWAY-CTRL] Relaying ZoneTransferAborted for Session #{} (target Zone #{}) to Old Zone",
        session.getSessionId(), msg.targetZoneId());
      sendBackendControl(zoneStream, session, msg, false);
    }
  }

  private void handlePreConnectFailure(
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
      BackendConnectionManager.EndpointKey oldKey =
        new BackendConnectionManager.EndpointKey(ServiceType.ZONE, oldEndpoint.host(), oldEndpoint.port());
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

  private static void closeOldZoneStream(ClientSession session, EndpointTarget oldEndpoint) {
    if (oldEndpoint == null) {
      return;
    }
    BackendConnectionManager.EndpointKey oldKey =
      new BackendConnectionManager.EndpointKey(ServiceType.ZONE, oldEndpoint.host(), oldEndpoint.port());
    Channel oldStream = session.getBackendStreams().remove(oldKey);
    if (oldStream != null && oldStream.isActive()) {
      SessionDisconnectedEvent disconnectEvent =
        new SessionDisconnectedEvent(session.getSessionId(), System.currentTimeMillis(), true);
      byte[] bytes = BackendForySerializationProvider.get().serialize(disconnectEvent);
      ByteBuf payloadBuf = oldStream.alloc().buffer(bytes.length).writeBytes(bytes);
      BackendEnvelope envelope = new BackendEnvelope(
        session.getSessionId(),
        session.getCharacterId(),
        ServiceType.ZONE,
        MessageType.SESSION_DISCONNECTED,
        payloadBuf
      );
      oldStream.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
        if (!f.isSuccess()) {
          log.warn("[GATEWAY-CTRL] Failed to send zone-transfer disconnect for Session #{}: {}",
            session.getSessionId(), f.cause() != null ? f.cause().getMessage() : "unknown");
        }
        oldStream.close();
      });
    }
  }

  private static void sendZoneTransferNotification(ClientSession session, SetSessionZoneControlMessage msg) {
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

  private static void sendToClient(Channel clientStream, PacketMessage msg) {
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

  private static void sendBackendControl(
      Channel stream,
      ClientSession session,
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
      msg.serviceId(),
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

  private static ClientSession resolveSession(ChannelHandlerContext ctx) {
    return (ctx != null && ctx.channel() != null)
      ? ctx.channel().attr(ClientSession.KEY).get()
      : null;
  }
}

package catalyst.server.gateway.handler;

import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.backend.BackendConnectionManager;
import catalyst.server.gateway.backend.BackendStreamFactory;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.EventLoop;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.util.concurrent.Future;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class SetSessionZoneHandler implements PacketHandler<SetSessionZoneControlMessage> {

  private final BackendConnectionManager connectionManager;
  private final GatewayTransferControlMessenger messenger;
  private volatile IndexedPacketRouter controlRouter;

  @Inject
  public SetSessionZoneHandler(BackendConnectionManager connectionManager) {
    this(connectionManager, new GatewayTransferControlMessenger());
  }

  SetSessionZoneHandler(BackendConnectionManager connectionManager, GatewayTransferControlMessenger messenger) {
    this.connectionManager = connectionManager;
    this.messenger = messenger;
  }

  public void setControlRouter(IndexedPacketRouter controlRouter) {
    this.controlRouter = controlRouter;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, SetSessionZoneControlMessage msg) {
    GatewayClientSession session = resolveSession(ctx);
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
        messenger.sendZoneTransferNotification(session, msg);
      }
      return;
    }

    // Initial world join (no live transfer notification needed) — swap atomically and close any stale stream
    if (!msg.notifyClient()) {
      session.swapZone(msg.zoneId(), newEndpoint);
      messenger.closeOldZoneStream(session, oldEndpoint);
      return;
    }

    // Authoritative transfer: pre-connect to target zone pod BEFORE touching oldZoneStream or swapping routing
    handleAuthoritativeTransfer(ctx, session, oldEndpoint, newEndpoint, msg);
  }

  private void handleAuthoritativeTransfer(ChannelHandlerContext ctx, GatewayClientSession session,
                                           EndpointTarget oldEndpoint, EndpointTarget newEndpoint,
                                           SetSessionZoneControlMessage msg) {
    if (connectionManager == null || ctx == null || ctx.channel() == null || ctx.channel().eventLoop() == null) {
      messenger.handlePreConnectFailure(ctx, session, oldEndpoint, msg, "Gateway connection manager unavailable");
      return;
    }

    connectionManager.getConnection(ServiceType.ZONE, newEndpoint.host(), newEndpoint.port(), ctx.channel().eventLoop())
      .addListener((Future<QuicChannel> connFuture) ->
        handlePreConnectResult(ctx, session, oldEndpoint, newEndpoint, msg, connFuture));
  }

  private void handlePreConnectResult(ChannelHandlerContext ctx, GatewayClientSession session,
                                      EndpointTarget oldEndpoint, EndpointTarget newEndpoint,
                                      SetSessionZoneControlMessage msg, Future<QuicChannel> connFuture) {
    if (!connFuture.isSuccess()) {
      Throwable cause = connFuture.cause();
      String causeMsg = cause != null ? cause.getMessage() : "connection refused";
      log.warn("[GATEWAY-CTRL] Pre-connect failed for Session #{} -> Zone #{} ({}:{}): {}",
        session.getSessionId(), msg.zoneId(), newEndpoint.host(), newEndpoint.port(), causeMsg);
      messenger.handlePreConnectFailure(ctx, session, oldEndpoint, msg, causeMsg);
      return;
    }

    GatewayClientSession.ZoneRoutingState prevState = session.swapZone(msg.zoneId(), newEndpoint);
    if (prevState.endpoint() != null && !prevState.endpoint().equals(newEndpoint)) {
      messenger.closeOldZoneStream(session, prevState.endpoint());
    }
    messenger.sendZoneTransferNotification(session, msg);
  }

  /**
   * Relays ZoneTransferRequestControlMessage from an Old Zone stream to the session's active WORLD stream.
   * If the cached WORLD stream has gone inactive, lazily opens a fresh stream via BackendConnectionManager.
   */
  public void handleTransferRequest(ChannelHandlerContext ctx, ZoneTransferRequestControlMessage msg) {
    GatewayClientSession session = resolveSession(ctx);
    if (session == null) {
      return;
    }

    EndpointTarget worldEndpoint = session.getWorldEndpoint();
    EndpointKey worldKey = (worldEndpoint != null)
      ? new EndpointKey(ServiceType.WORLD, worldEndpoint.host(), worldEndpoint.port())
      : null;

    if (relayToActiveWorldStream(session, worldKey, msg)) {
      return;
    }

    Channel clientStream = session.getClientStreamChannel();
    if (!canReconnectWorld(ctx, worldKey, clientStream)) {
      messenger.abortTransferWorldUnavailable(ctx, session, msg);
      return;
    }

    reconnectWorldAndRelay(ctx, session, worldEndpoint, worldKey, clientStream, msg);
  }

  private boolean relayToActiveWorldStream(
      GatewayClientSession session,
      EndpointKey worldKey,
      ZoneTransferRequestControlMessage msg) {
    Channel worldStream = (worldKey != null) ? session.getBackendStreams().get(worldKey) : null;
    if (worldStream == null || !worldStream.isActive()) {
      return false;
    }
    log.info("[GATEWAY-CTRL] Relaying ZoneTransferRequest for Session #{} (Zone #{} -> #{}) to WORLD",
      session.getSessionId(), msg.sourceZoneId(), msg.targetZoneId());
    messenger.sendBackendControl(worldStream, session, msg, false);
    return true;
  }

  private boolean canReconnectWorld(
      ChannelHandlerContext ctx,
      EndpointKey worldKey,
      Channel clientStream) {
    return worldKey != null
      && connectionManager != null
      && ctx != null
      && ctx.channel() != null
      && ctx.channel().eventLoop() != null
      && clientStream != null
      && clientStream.isActive();
  }

  private void reconnectWorldAndRelay(
      ChannelHandlerContext ctx,
      GatewayClientSession session,
      EndpointTarget worldEndpoint,
      EndpointKey worldKey,
      Channel clientStream,
      ZoneTransferRequestControlMessage msg) {
    log.info("[GATEWAY-CTRL] WORLD stream missing/inactive for Session #{}; reconnecting to {}:{} for zone transfer #{} -> #{}",
      session.getSessionId(), worldEndpoint.host(), worldEndpoint.port(), msg.sourceZoneId(), msg.targetZoneId());

    EventLoop eventLoop = ctx.channel().eventLoop();
    connectionManager.getConnection(ServiceType.WORLD, worldEndpoint.host(), worldEndpoint.port(), eventLoop)
      .addListener((Future<QuicChannel> connFuture) -> {
        if (!connFuture.isSuccess() || connFuture.getNow() == null) {
          log.warn("[GATEWAY-CTRL] WORLD reconnect failed for Session #{}: {}",
            session.getSessionId(), connFuture.cause() != null ? connFuture.cause().getMessage() : "unavailable");
          BackendStreamFactory.runOnEventLoop(
            eventLoop,
            () -> messenger.abortTransferWorldUnavailable(ctx, session, msg)
          );
          return;
        }

        QuicChannel worldQuicChannel = connFuture.getNow();
        BackendStreamFactory.openBidirectionalStream(worldQuicChannel, clientStream, session, controlRouter)
          .addListener((Future<QuicStreamChannel> streamFuture) -> {
            if (!streamFuture.isSuccess() || streamFuture.getNow() == null) {
              log.warn("[GATEWAY-CTRL] Failed to open WORLD stream for Session #{}: {}",
                session.getSessionId(), streamFuture.cause() != null ? streamFuture.cause().getMessage() : "unknown");
              BackendStreamFactory.runOnEventLoop(
                eventLoop,
                () -> messenger.abortTransferWorldUnavailable(ctx, session, msg)
              );
              return;
            }

            Channel newStream = streamFuture.getNow();
            BackendStreamFactory.runOnEventLoop(
              eventLoop,
              () -> installWorldStreamAndRelay(session, worldEndpoint, worldKey, clientStream, newStream, msg)
            );
          });
      });
  }

  private void installWorldStreamAndRelay(
      GatewayClientSession session,
      EndpointTarget worldEndpoint,
      EndpointKey worldKey,
      Channel clientStream,
      Channel newStream,
      ZoneTransferRequestControlMessage msg) {
    if (!clientStream.isActive() || !worldEndpoint.equals(session.getWorldEndpoint())) {
      newStream.close();
      return;
    }
    Channel activeWorldStream = session.getBackendStreams().compute(worldKey, (k, curr) ->
      (curr != null && curr.isActive()) ? curr : newStream
    );
    if (activeWorldStream != newStream) {
      newStream.close();
    }
    log.info("[GATEWAY-CTRL] Re-established WORLD stream for Session #{}; relaying ZoneTransferRequest #{} -> #{}",
      session.getSessionId(), msg.sourceZoneId(), msg.targetZoneId());
    messenger.sendBackendControl(activeWorldStream, session, msg, false);
  }

  /**
   * Relays ZoneTransferAbortedControlMessage from WORLD to the session's active Old Zone stream.
   */
  public void handleTransferAborted(ChannelHandlerContext ctx, ZoneTransferAbortedControlMessage msg) {
    GatewayClientSession session = resolveSession(ctx);
    if (session == null) {
      return;
    }

    EndpointTarget zoneEndpoint = session.getZoneEndpoint();
    Channel zoneStream = (zoneEndpoint != null)
      ? session.getBackendStreams().get(
          new EndpointKey(ServiceType.ZONE, zoneEndpoint.host(), zoneEndpoint.port()))
      : null;

    if (zoneStream != null && zoneStream.isActive()) {
      log.info("[GATEWAY-CTRL] Relaying ZoneTransferAborted for Session #{} (target Zone #{}) to Old Zone",
        session.getSessionId(), msg.targetZoneId());
      messenger.sendBackendControl(zoneStream, session, msg, false);
    }
  }

  private static GatewayClientSession resolveSession(ChannelHandlerContext ctx) {
    return (ctx != null && ctx.channel() != null)
      ? ctx.channel().attr(GatewayClientSession.KEY).get()
      : null;
  }
}

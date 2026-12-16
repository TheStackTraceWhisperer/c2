package catalyst.server.world;

import catalyst.server.core.SessionContext;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.protocol.EndpointTarget;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.server.repository.CharacterRepository;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.server.world.registry.WorldSessionRegistry;
import catalyst.server.world.registry.ZoneRegistry;
import io.micronaut.core.annotation.Nullable;
import io.netty.channel.ChannelHandlerContext;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static catalyst.protocol.EventLoopTasks.runOnChannelEventLoop;

/**
 * Coordinates authoritative cross-zone player transfers, rollback tracking, DB persistence,
 * and control/rejection message emission for a realm.
 */
@Slf4j
public class ZoneTransferCoordinator {

  private final int realmId;
  private final ZoneRegistry zoneRegistry;
  private final WorldSessionRegistry sessionRegistry;
  private final CharacterRepository characterRepository;
  private final VirtualThreadTaskDispatcher dispatcher;
  private final SpawnCoordinateResolver spawnResolver;
  private final Map<Long, TransferRollback> pendingRollbacks = new ConcurrentHashMap<>();

  private record TransferRollback(
      long characterId,
      int sourceZoneId,
      EndpointTarget sourceEndpoint,
      float prevX,
      float prevY,
      float prevZ,
      float prevYaw,
      float prevPitch,
      int failedTargetZoneId
  ) {}

  public ZoneTransferCoordinator(
      int realmId,
      ZoneRegistry zoneRegistry,
      WorldSessionRegistry sessionRegistry,
      CharacterRepository characterRepository,
      VirtualThreadTaskDispatcher dispatcher,
      SpawnCoordinateResolver spawnResolver) {
    this.realmId = realmId;
    this.zoneRegistry = Objects.requireNonNull(zoneRegistry, "zoneRegistry must not be null");
    this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
    this.characterRepository = Objects.requireNonNull(characterRepository, "characterRepository must not be null");
    this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    this.spawnResolver = Objects.requireNonNull(spawnResolver, "spawnResolver must not be null");
  }

  public void clearRollback(long sessionId) {
    pendingRollbacks.remove(sessionId);
  }

  public void transferPlayer(long sessionId, long characterId, int targetZoneId) {
    orchestrateTransfer(
        sessionId,
        characterId,
        targetZoneId,
        false,
        null,
        ZoneTransferNotification.DEFAULT_FADE_DURATION_MS,
        null
    );
  }

  void handleZoneTransferRequest(ChannelHandlerContext ctx, ZoneTransferRequestControlMessage req) {
    Long sid = ctx.channel().attr(SessionContext.SESSION_ID).get();
    Long cid = ctx.channel().attr(SessionContext.CHARACTER_ID).get();
    if (sid == null || sid <= 0L || cid == null || cid <= 0L) {
      log.warn("[WORLD-SERVER] Ignoring ZoneTransferRequest with invalid SessionContext (sid={}, cid={})", sid, cid);
      return;
    }

    SpawnCoordinateResolver.SpawnTarget explicitSpawn =
        (req.destX() != 0.0f || req.destY() != 0.0f || req.destZ() != 0.0f)
            ? new SpawnCoordinateResolver.SpawnTarget(req.destX(), req.destY(), req.destZ(), req.destYaw(), req.destPitch())
            : null;
    int fadeDurationMs = req.fadeDurationMs() > 0
        ? req.fadeDurationMs()
        : ZoneTransferNotification.DEFAULT_FADE_DURATION_MS;

    orchestrateTransfer(sid, cid, req.targetZoneId(), true, explicitSpawn, fadeDurationMs, ctx);
  }

  void handleWorldWarpRequest(ChannelHandlerContext ctx, WorldWarpRequest req) {
    Long sid = ctx.channel().attr(SessionContext.SESSION_ID).get();
    Long cid = ctx.channel().attr(SessionContext.CHARACTER_ID).get();
    if (sid == null || sid <= 0L || cid == null || cid <= 0L) {
      log.warn("[WORLD-SERVER] Ignoring WorldWarpRequest with invalid SessionContext (sid={}, cid={})", sid, cid);
      return;
    }

    orchestrateTransfer(
        sid,
        cid,
        req.targetZoneId(),
        false,
        null,
        ZoneTransferNotification.DEFAULT_FADE_DURATION_MS,
        ctx
    );
  }

  void handleZoneTransferFailed(ChannelHandlerContext ctx, ZoneTransferFailedControlMessage msg) {
    Long sid = ctx.channel().attr(SessionContext.SESSION_ID).get();
    Long cid = ctx.channel().attr(SessionContext.CHARACTER_ID).get();
    log.warn("[WORLD-SERVER] Received ZoneTransferFailed for Session #{} (Char #{}): Zone #{} -> #{} ({})",
        sid, cid, msg.sourceZoneId(), msg.targetZoneId(), msg.reason());

    dispatcher.dispatch(() -> {
      zoneRegistry.evictZone(realmId, msg.targetZoneId());

      TransferRollback rollback = (sid != null) ? pendingRollbacks.get(sid) : null;
      if (rollback != null && rollback.failedTargetZoneId() == msg.targetZoneId()) {
        pendingRollbacks.remove(sid, rollback);
        try {
          characterRepository.updatePosition(
              rollback.characterId(),
              rollback.sourceZoneId(),
              rollback.prevX(),
              rollback.prevY(),
              rollback.prevZ(),
              rollback.prevYaw(),
              rollback.prevPitch()
          );
          sessionRegistry.updateZone(sid, rollback.sourceZoneId(), rollback.sourceEndpoint());
          log.info("[WORLD-SERVER] Rolled back Char #{} (Session #{}) to source Zone #{} after target Zone #{} connect failure",
              rollback.characterId(), sid, rollback.sourceZoneId(), msg.targetZoneId());
        } catch (Exception e) {
          log.error("[WORLD-SERVER] Failed to roll back Char #{} to Zone #{}: {}",
              rollback.characterId(), rollback.sourceZoneId(), e.getMessage(), e);
        }
      } else if (sid != null && msg.sourceZoneId() > 0) {
        EndpointTarget sourceEndpoint = zoneRegistry.getZoneEndpoint(realmId, msg.sourceZoneId());
        sessionRegistry.updateZone(sid, msg.sourceZoneId(), sourceEndpoint);
      }
    });
  }

  private void orchestrateTransfer(
      long sessionId,
      long characterId,
      int targetZoneId,
      boolean fromZoneLine,
      @Nullable SpawnCoordinateResolver.SpawnTarget explicitSpawn,
      int fadeDurationMs,
      @Nullable ChannelHandlerContext requestCtx) {
    WorldSessionRegistry.WorldPlayerSession session = sessionRegistry.getSession(sessionId);
    if (session == null) {
      session = sessionRegistry.getByCharacterId(characterId);
    }

    ChannelHandlerContext ctx = resolveActiveContext(session, requestCtx);

    if (session == null || ctx == null) {
      log.error("[WORLD-SERVER] Cannot transfer Player #{}: active session stream not found", characterId);
      if (ctx != null) {
        emitRejection(
            ctx, sessionId, characterId, 0, targetZoneId, fromZoneLine,
            ZoneTransferRejectedNotification.INVALID_SESSION,
            "Active world session not found"
        );
      }
      return;
    }

    final long resolvedSessionId = session.getSessionId();
    final long resolvedCharId = session.getCharacterId();
    final int sourceZoneId = session.getCurrentZoneId();
    final EndpointTarget sourceEndpoint = session.getCurrentZoneEndpoint();

    dispatcher.dispatch(() -> dispatchTransfer(
        ctx, resolvedSessionId, resolvedCharId, sourceZoneId, sourceEndpoint,
        targetZoneId, fromZoneLine, explicitSpawn, fadeDurationMs));
  }

  private void dispatchTransfer(
      ChannelHandlerContext ctx,
      long resolvedSessionId,
      long resolvedCharId,
      int sourceZoneId,
      EndpointTarget sourceEndpoint,
      int targetZoneId,
      boolean fromZoneLine,
      @Nullable SpawnCoordinateResolver.SpawnTarget explicitSpawn,
      int fadeDurationMs) {
    EndpointTarget targetZoneEndpoint = zoneRegistry.refreshZoneEndpoint(realmId, targetZoneId);
    if (targetZoneEndpoint == null) {
      log.warn("[WORLD-SERVER] Target Zone #{} is unavailable (OFFLINE or unprovisioned) for Realm #{}; rejecting transfer for Char #{}",
          targetZoneId, realmId, resolvedCharId);
      emitRejection(ctx, resolvedSessionId, resolvedCharId, sourceZoneId, targetZoneId, fromZoneLine,
          ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "Zone #" + targetZoneId + " is currently unavailable");
      return;
    }

    Optional<CharacterRecord> charOpt = characterRepository.findById(resolvedCharId);
    SpawnCoordinateResolver.SpawnTarget spawn = (explicitSpawn != null)
        ? explicitSpawn
        : spawnResolver.resolve(charOpt, sourceZoneId, targetZoneId);
    recordPendingRollback(resolvedSessionId, resolvedCharId, sourceEndpoint, targetZoneId, charOpt);

    if (!persistTransferPosition(ctx, resolvedSessionId, resolvedCharId, sourceZoneId, targetZoneId, fromZoneLine, spawn)) {
      return;
    }

    sessionRegistry.updateZone(resolvedSessionId, targetZoneId, targetZoneEndpoint);
    log.info("[WORLD-SERVER] Orchestrating Authoritative Handoff for Session #{} (Char #{}) Zone #{} -> Zone #{} ({}:{})",
        resolvedSessionId, resolvedCharId, sourceZoneId, targetZoneId, targetZoneEndpoint.host(), targetZoneEndpoint.port());

    sendSetSessionZoneControl(ctx, resolvedSessionId, resolvedCharId, sourceZoneId,
        targetZoneId, targetZoneEndpoint, spawn, fadeDurationMs);
  }

  private void recordPendingRollback(
      long sessionId,
      long characterId,
      EndpointTarget sourceEndpoint,
      int targetZoneId,
      Optional<CharacterRecord> charOpt) {
    if (charOpt.isEmpty()) {
      return;
    }
    CharacterRecord prev = charOpt.get();
    pendingRollbacks.put(sessionId, new TransferRollback(
        characterId, prev.zoneId(), sourceEndpoint,
        prev.posX(), prev.posY(), prev.posZ(), prev.rotYaw(), prev.rotPitch(), targetZoneId
    ));
  }

  private boolean persistTransferPosition(
      ChannelHandlerContext ctx,
      long sessionId,
      long characterId,
      int sourceZoneId,
      int targetZoneId,
      boolean fromZoneLine,
      SpawnCoordinateResolver.SpawnTarget spawn) {
    try {
      characterRepository.updatePosition(
          characterId, targetZoneId, spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch());
      return true;
    } catch (Exception e) {
      pendingRollbacks.remove(sessionId);
      log.error("[WORLD-SERVER] Failed to persist zone transfer for Char #{} -> Zone #{}: {}",
          characterId, targetZoneId, e.getMessage(), e);
      emitRejection(ctx, sessionId, characterId, sourceZoneId, targetZoneId, fromZoneLine,
          ZoneTransferRejectedNotification.INTERNAL_ERROR, "Failed to save zone transfer");
      return false;
    }
  }

  private static void sendSetSessionZoneControl(
      ChannelHandlerContext ctx,
      long sessionId,
      long characterId,
      int sourceZoneId,
      int targetZoneId,
      EndpointTarget targetZoneEndpoint,
      SpawnCoordinateResolver.SpawnTarget spawn,
      int fadeDurationMs) {
    runOnChannelEventLoop(ctx, () -> {
      if (ctx.channel() != null) {
        ctx.channel().attr(SessionContext.SESSION_ID).set(sessionId);
        ctx.channel().attr(SessionContext.CHARACTER_ID).set(characterId);
      }
      ctx.writeAndFlush(new SetSessionZoneControlMessage(
          sourceZoneId, targetZoneId, targetZoneEndpoint.host(), targetZoneEndpoint.port(),
          spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch(), fadeDurationMs, true));
    });
  }

  @Nullable
  private static ChannelHandlerContext resolveActiveContext(
      @Nullable WorldSessionRegistry.WorldPlayerSession session,
      @Nullable ChannelHandlerContext requestCtx) {
    if (requestCtx != null && requestCtx.channel() != null && requestCtx.channel().isActive()) {
      if (session != null && session.getContext() != requestCtx) {
        session.setContext(requestCtx);
      }
      return requestCtx;
    }
    if (session != null && session.getContext() != null
        && session.getContext().channel() != null && session.getContext().channel().isActive()) {
      return session.getContext();
    }
    return null;
  }

  private void emitRejection(
      ChannelHandlerContext ctx,
      long sessionId,
      long characterId,
      int sourceZoneId,
      int targetZoneId,
      boolean fromZoneLine,
      short reasonCode,
      String message) {
    runOnChannelEventLoop(ctx, () -> {
      if (ctx.channel() != null) {
        ctx.channel().attr(SessionContext.SESSION_ID).set(sessionId);
        ctx.channel().attr(SessionContext.CHARACTER_ID).set(characterId);
      }
      ctx.writeAndFlush(new ZoneTransferRejectedNotification(targetZoneId, reasonCode, message));
      if (fromZoneLine) {
        ctx.writeAndFlush(new ZoneTransferAbortedControlMessage(sourceZoneId, targetZoneId, message));
      }
    });
  }
}

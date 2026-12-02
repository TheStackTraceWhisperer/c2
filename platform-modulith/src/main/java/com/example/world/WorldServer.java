package com.example.world;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.protocol.MessageType;
import com.example.config.WorldServerProperties;
import com.example.server.AbstractBackendServer;
import com.example.server.SessionContext;
import com.example.server.codec.BackendForySerializationProvider;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.entity.CharacterRecord;
import com.example.server.entity.ZoneLineRecord;
import com.example.server.handler.SessionDisconnectedHandler;
import com.example.server.protocol.EndpointTarget;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.protocol.ZoneTransferAbortedControlMessage;
import com.example.server.protocol.ZoneTransferFailedControlMessage;
import com.example.server.protocol.ZoneTransferRequestControlMessage;
import com.example.server.repository.CharacterRepository;
import com.example.server.repository.ZoneLineJdbcRepository;
import com.example.world.dto.WorldWarpRequest;
import com.example.world.dto.ZoneTransferNotification;
import com.example.world.dto.ZoneTransferRejectedNotification;
import com.example.world.handler.JoinWorldRequestHandler;
import com.example.world.registry.WorldSessionRegistry;
import com.example.world.registry.ZoneRegistry;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.concurrent.EventExecutor;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Context
@Requires(env = "world")
public class WorldServer extends AbstractBackendServer {

  @Getter
  @Value("${app.world.realm-id:1}")
  private int realmId;

  private final ZoneRegistry zoneRegistry;
  private final WorldSessionRegistry sessionRegistry;
  private final CharacterRepository characterRepository;
  private final VirtualThreadTaskDispatcher dispatcher;
  private final JoinWorldRequestHandler joinWorldHandler;
  private final SessionDisconnectedHandler sessionDisconnectedHandler;
  @Nullable
  private final ZoneLineJdbcRepository zoneLineRepository;

  private final Map<Long, TransferRollback> pendingRollbacks = new ConcurrentHashMap<>();
  private final Map<Integer, SpawnTarget> targetZoneDefaultSpawns = new ConcurrentHashMap<>();

  @Inject
  public WorldServer(
    WorldServerProperties properties,
    ZoneRegistry zoneRegistry,
    WorldSessionRegistry sessionRegistry,
    CharacterRepository characterRepository,
    VirtualThreadTaskDispatcher dispatcher,
    JoinWorldRequestHandler joinWorldHandler,
    SessionDisconnectedHandler sessionDisconnectedHandler,
    @Nullable ZoneLineJdbcRepository zoneLineRepository) {
    super("WORLD", properties.getHost(), properties.getPort());
    this.realmId = properties.getRealmId();
    this.zoneRegistry = zoneRegistry;
    this.sessionRegistry = sessionRegistry;
    this.characterRepository = characterRepository;
    this.dispatcher = dispatcher;
    this.joinWorldHandler = joinWorldHandler;
    this.sessionDisconnectedHandler = sessionDisconnectedHandler;
    this.zoneLineRepository = zoneLineRepository;
  }

  @PostConstruct
  public void init() throws Exception {
    registerHandlers();

    log.info("[WORLD-SERVER] Booting World Coordinator for Realm #{}. Loading zone topology from database...", realmId);
    zoneRegistry.refreshFromDatabase(realmId);
    loadTargetZoneDefaultSpawns();

    start();
  }

  private void loadTargetZoneDefaultSpawns() {
    targetZoneDefaultSpawns.clear();
    if (zoneLineRepository == null) {
      return;
    }
    try {
      for (ZoneLineRecord line : zoneLineRepository.findAll()) {
        targetZoneDefaultSpawns.putIfAbsent(
          line.targetZoneId(),
          new SpawnTarget(line.destX(), line.destY(), line.destZ(), line.destYaw(), line.destPitch())
        );
      }
      log.info("[WORLD-SERVER] Cached default safe spawns for {} target zones from game.zone_lines",
        targetZoneDefaultSpawns.size());
    } catch (Exception e) {
      log.warn("[WORLD-SERVER] Could not pre-cache target zone spawns: {}", e.getMessage());
    }
  }

  private void registerHandlers() {
    router.register(MessageType.JOIN_WORLD_REQUEST, joinWorldHandler);
    router.register(MessageType.SESSION_DISCONNECTED, sessionDisconnectedHandler);
    router.register(MessageType.CTRL_ZONE_TRANSFER_REQUEST, (ctx, msg) ->
      handleZoneTransferRequest(ctx, (ZoneTransferRequestControlMessage) msg));
    router.register(MessageType.WORLD_WARP_REQUEST, (ctx, msg) ->
      handleWorldWarpRequest(ctx, (WorldWarpRequest) msg));
    router.register(MessageType.CTRL_ZONE_TRANSFER_FAILED, (ctx, msg) ->
      handleZoneTransferFailed(ctx, (ZoneTransferFailedControlMessage) msg));

    sessionDisconnectedHandler.onDisconnect(e -> {
      if (e.zoneTransfer()) {
        return;
      }
      log.info("[WORLD-SERVER] Evicting session #{} from WorldSessionRegistry", e.sessionId());
      pendingRollbacks.remove(e.sessionId());
      sessionRegistry.removeSession(e.sessionId());
    });
  }

  @Override
  protected void warmupCodecs() {
    super.warmupCodecs();
    var backendFory = BackendForySerializationProvider.get();
    backendFory.deserialize(backendFory.serialize(new SetSessionZoneControlMessage(0, "", 0)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferRequestControlMessage(0, 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferAbortedControlMessage(0, 0, "warmup")));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferFailedControlMessage(0, 0, "warmup")));

    var clientFory = ForySerializationProvider.get();
    clientFory.deserialize(clientFory.serialize(new ZoneTransferNotification(0, "", 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    clientFory.deserialize(clientFory.serialize(new ZoneTransferRejectedNotification(0, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "warmup")));
    clientFory.deserialize(clientFory.serialize(new WorldWarpRequest(0)));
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

    SpawnTarget explicitSpawn = (req.destX() != 0.0f || req.destY() != 0.0f || req.destZ() != 0.0f)
      ? new SpawnTarget(req.destX(), req.destY(), req.destZ(), req.destYaw(), req.destPitch())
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

  private void orchestrateTransfer(
      long sessionId,
      long characterId,
      int targetZoneId,
      boolean fromZoneLine,
      @Nullable SpawnTarget explicitSpawn,
      int fadeDurationMs,
      @Nullable ChannelHandlerContext requestCtx) {
    WorldSessionRegistry.WorldPlayerSession session = sessionRegistry.getSession(sessionId);
    if (session == null) {
      session = sessionRegistry.getByCharacterId(characterId);
    }

    ChannelHandlerContext ctx;
    if (requestCtx != null && requestCtx.channel() != null && requestCtx.channel().isActive()) {
      ctx = requestCtx;
      if (session != null && session.getContext() != requestCtx) {
        session.setContext(requestCtx);
      }
    } else if (session != null && session.getContext() != null
        && session.getContext().channel() != null && session.getContext().channel().isActive()) {
      ctx = session.getContext();
    } else {
      ctx = null;
    }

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

    dispatcher.dispatch(() -> {
      // Strictly resolve target zone ONLINE status & endpoint from ZoneRegistry (refreshed from DB)
      EndpointTarget targetZoneEndpoint = zoneRegistry.refreshZoneEndpoint(realmId, targetZoneId);
      if (targetZoneEndpoint == null) {
        log.warn("[WORLD-SERVER] Target Zone #{} is unavailable (OFFLINE or unprovisioned) for Realm #{}; rejecting transfer for Char #{}",
          targetZoneId, realmId, resolvedCharId);
        emitRejection(
          ctx,
          resolvedSessionId,
          resolvedCharId,
          sourceZoneId,
          targetZoneId,
          fromZoneLine,
          ZoneTransferRejectedNotification.ZONE_UNAVAILABLE,
          "Zone #" + targetZoneId + " is currently unavailable"
        );
        return;
      }

      Optional<CharacterRecord> charOpt = characterRepository.findById(resolvedCharId);
      SpawnTarget spawn = (explicitSpawn != null)
        ? explicitSpawn
        : resolveSpawnCoordinates(charOpt, sourceZoneId, targetZoneId);

      // Record pre-transfer state so Gateway pre-connect failure can roll back cleanly
      if (charOpt.isPresent()) {
        CharacterRecord prev = charOpt.get();
        pendingRollbacks.put(resolvedSessionId, new TransferRollback(
          resolvedCharId,
          prev.zoneId(),
          sourceEndpoint,
          prev.posX(), prev.posY(), prev.posZ(),
          prev.rotYaw(), prev.rotPitch(),
          targetZoneId
        ));
      }

      try {
        characterRepository.updatePosition(
          resolvedCharId,
          targetZoneId,
          spawn.x(),
          spawn.y(),
          spawn.z(),
          spawn.yaw(),
          spawn.pitch()
        );
      } catch (Exception e) {
        pendingRollbacks.remove(resolvedSessionId);
        log.error("[WORLD-SERVER] Failed to persist zone transfer for Char #{} -> Zone #{}: {}",
          resolvedCharId, targetZoneId, e.getMessage(), e);
        emitRejection(
          ctx,
          resolvedSessionId,
          resolvedCharId,
          sourceZoneId,
          targetZoneId,
          fromZoneLine,
          ZoneTransferRejectedNotification.INTERNAL_ERROR,
          "Failed to save zone transfer"
        );
        return;
      }

      sessionRegistry.updateZone(resolvedSessionId, targetZoneId, targetZoneEndpoint);

      log.info("[WORLD-SERVER] Orchestrating Authoritative Handoff for Session #{} (Char #{}) Zone #{} -> Zone #{} ({}:{})",
        resolvedSessionId, resolvedCharId, sourceZoneId, targetZoneId, targetZoneEndpoint.host(), targetZoneEndpoint.port());

      runOnChannelEventLoop(ctx, () -> {
        if (ctx.channel() != null) {
          ctx.channel().attr(SessionContext.SESSION_ID).set(resolvedSessionId);
          ctx.channel().attr(SessionContext.CHARACTER_ID).set(resolvedCharId);
        }
        ctx.writeAndFlush(new SetSessionZoneControlMessage(
          sourceZoneId,
          targetZoneId,
          targetZoneEndpoint.host(),
          targetZoneEndpoint.port(),
          spawn.x(),
          spawn.y(),
          spawn.z(),
          spawn.yaw(),
          spawn.pitch(),
          fadeDurationMs,
          true
        ));
      });
    });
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

  private SpawnTarget resolveSpawnCoordinates(Optional<CharacterRecord> charOpt, int sourceZoneId, int targetZoneId) {
    if (zoneLineRepository != null && sourceZoneId > 0) {
      Optional<ZoneLineRecord> matchingLine = zoneLineRepository.findBySourceZoneId(sourceZoneId).stream()
        .filter(line -> line.targetZoneId() == targetZoneId)
        .findFirst();
      if (matchingLine.isPresent()) {
        ZoneLineRecord line = matchingLine.get();
        return new SpawnTarget(line.destX(), line.destY(), line.destZ(), line.destYaw(), line.destPitch());
      }
    }

    if (charOpt.isPresent()) {
      CharacterRecord c = charOpt.get();
      if (c.zoneId() == targetZoneId) {
        return new SpawnTarget(c.posX(), c.posY(), c.posZ(), c.rotYaw(), c.rotPitch());
      }
      if (c.hpZoneId() == targetZoneId) {
        return new SpawnTarget(c.hpPosX(), c.hpPosY(), c.hpPosZ(), 0.0f, 0.0f);
      }
    }

    SpawnTarget safeDefault = targetZoneDefaultSpawns.get(targetZoneId);
    if (safeDefault != null) {
      return safeDefault;
    }

    return new SpawnTarget(0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
  }

  private void runOnChannelEventLoop(ChannelHandlerContext ctx, Runnable task) {
    if (ctx == null) {
      return;
    }
    EventExecutor executor = ctx.executor();
    if (executor == null || executor.inEventLoop()) {
      task.run();
    } else {
      executor.execute(task);
    }
  }

  private record SpawnTarget(float x, float y, float z, float yaw, float pitch) {}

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
}

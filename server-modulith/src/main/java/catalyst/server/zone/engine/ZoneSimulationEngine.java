package catalyst.server.zone.engine;

import catalyst.server.config.ZoneServerProperties;
import catalyst.server.core.SessionContext;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.entity.CharacterStateSnapshot;
import catalyst.server.entity.ZoneLineRecord;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.server.repository.CharacterRepository;
import catalyst.server.repository.NpcJdbcRepository;
import catalyst.data.zoneinstance.ZoneInstanceJdbcRepository;
import catalyst.server.repository.ZoneLineJdbcRepository;
import catalyst.server.zone.collision.ZoneCollisionService;
import catalyst.server.zone.collision.ZoneMovementValidator;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import catalyst.server.zone.patrol.NpcPatrolSimulation;
import catalyst.server.zone.spatial.FastMath3D;
import catalyst.server.zone.spatial.SpatialGrid;
import catalyst.server.zone.spatial.ZoneTriggerTracker;
import catalyst.server.zone.state.ZoneEntityState;
import io.micronaut.core.annotation.Nullable;
import io.netty.channel.ChannelHandlerContext;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static catalyst.protocol.EventLoopTasks.runOnChannelEventLoop;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Singleton
public class ZoneSimulationEngine {

  public static final int TICK_RATE_HZ = 20;
  public static final long TICK_INTERVAL_MS = 1000 / TICK_RATE_HZ; // 50ms
  public static final float MAX_SPEED_UNITS_PER_SEC = 25.0f;
  public static final float MAX_DISTANCE_PER_TICK = (MAX_SPEED_UNITS_PER_SEC / TICK_RATE_HZ) * 2.0f; // 2.5m tolerance
  public static final int MAX_MOVEMENT_QUEUE_SIZE = 4096;
  public static final int MAX_SPAWNS_PER_DELTA = 30;
  public static final int MAX_UPDATES_PER_DELTA = 60;
  public static final int MAX_DESPAWNS_PER_DELTA = 100;
  private static final long FLUSH_INTERVAL_TICKS = 600L; // 30s
  private static final int MAX_DEFERRED_MOVEMENTS_PER_CHAR = 64;
  public static final long ZONELINE_COOLDOWN_MS = PendingTransferTracker.DEFAULT_ZONELINE_COOLDOWN_MS;

  private final ZoneServerProperties properties;
  private final SpatialGrid spatialGrid;
  private final CharacterRepository characterRepository;
  private final ZoneLineJdbcRepository zoneLineRepository;
  private final VirtualThreadTaskDispatcher dispatcher;
  private final ZoneCollisionService collisionService;
  private final NpcPatrolSimulation patrolSimulation;
  @Nullable private final NpcJdbcRepository npcRepository;
  @Nullable private final ZoneInstanceJdbcRepository zoneInstanceRepository;

  private final AtomicLong currentTick = new AtomicLong(0L);

  private final Map<Long, ZoneEntityState> entities = new ConcurrentHashMap<>();
  private final Map<Long, Long> sessionToCharacter = new ConcurrentHashMap<>();
  private final Queue<QueuedMovement> movementQueue = new ConcurrentLinkedQueue<>();
  private final AtomicInteger movementQueueSize = new AtomicInteger(0);
  private final ConcurrentLinkedQueue<Runnable> commandQueue = new ConcurrentLinkedQueue<>();
  private final Set<Long> pendingLoads = ConcurrentHashMap.newKeySet();
  private final Map<Long, List<QueuedMovement>> deferredMovements = new HashMap<>();
  private final List<QueuedMovement> readyDeferredMovements = new ArrayList<>();
  private final List<ZoneLineRecord> cachedZoneLines = new CopyOnWriteArrayList<>();
  private final PendingTransferTracker transferTracker = new PendingTransferTracker();
  private final ZoneTriggerTracker triggerTracker = new ZoneTriggerTracker();
  private ScheduledExecutorService tickExecutor;

  enum MovementOutcome {
    ACCEPTED(false),
    CLAMPED(true),
    REJECTED(true);

    private final boolean reconciled;

    MovementOutcome(boolean reconciled) {
      this.reconciled = reconciled;
    }

    boolean isReconciled() {
      return reconciled;
    }
  }

  private record MovementStepResult(
      MovementOutcome outcome,
      float x,
      float y,
      float z,
      float vx,
      float vy,
      float vz,
      double horizontalDisplacement
  ) {}

  @Inject
  public ZoneSimulationEngine(
      ZoneServerProperties properties,
      SpatialGrid spatialGrid,
      CharacterRepository characterRepository,
      ZoneLineJdbcRepository zoneLineRepository,
      VirtualThreadTaskDispatcher dispatcher,
      ZoneCollisionService collisionService,
      NpcPatrolSimulation patrolSimulation,
      @Nullable NpcJdbcRepository npcRepository,
      @Nullable ZoneInstanceJdbcRepository zoneInstanceRepository) {
    this.properties = properties;
    this.spatialGrid = spatialGrid;
    this.characterRepository = characterRepository;
    this.zoneLineRepository = zoneLineRepository;
    this.dispatcher = dispatcher;
    this.collisionService = collisionService;
    this.patrolSimulation = patrolSimulation;
    this.npcRepository = npcRepository;
    this.zoneInstanceRepository = zoneInstanceRepository;
  }

  public record QueuedMovement(
    ChannelHandlerContext ctx,
    long sessionId,
    long characterId,
    PlayerMovementRequest request
  ) {}

  public ZoneTriggerTracker getTriggerTracker() {
    return triggerTracker;
  }

  @PostConstruct
  public void start() {
    cachedZoneLines.addAll(zoneLineRepository.findBySourceZoneId(properties.getZoneId()));
    ZoneDatVolumeHelper.loadZoneVolumes(properties, collisionService, cachedZoneLines, triggerTracker);
    log.info("[ZONE-ENGINE] Loaded {} trigger zone lines for Zone #{}", cachedZoneLines.size(), properties.getZoneId());

    ZoneNpcLoader.loadAuthenticNpcs(
        npcRepository, properties, collisionService, patrolSimulation, entities, spatialGrid);

    tickExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "zone-simulation-loop");
      t.setDaemon(true);
      return t;
    });

    tickExecutor.scheduleAtFixedRate(this::tick, 0, TICK_INTERVAL_MS, TimeUnit.MILLISECONDS);
    log.info("[ZONE-ENGINE] 20 Hz Authoritative Spatial Simulation initialized for Zone #{}", properties.getZoneId());
  }

  private void applyEntityRegistration(
      long sessionId,
      long characterId,
      ChannelHandlerContext ctx,
      Optional<CharacterRecord> recordOpt) {
    sessionToCharacter.put(sessionId, characterId);
    int zoneId = properties.getZoneId();

    entities.compute(characterId, (id, existing) -> {
      if (existing != null) {
        if (existing.getSessionId() != sessionId) {
          sessionToCharacter.remove(existing.getSessionId(), characterId);
          existing.setSessionId(sessionId);
        }
        existing.setChannelContext(ctx);
        existing.setZoneId(zoneId);
        return existing;
      }

      float initX = recordOpt.map(CharacterRecord::posX).orElse(0.0f);
      float initY = recordOpt.map(CharacterRecord::posY).orElse(0.0f);
      float initZ = recordOpt.map(CharacterRecord::posZ).orElse(0.0f);
      float initYaw = recordOpt.map(CharacterRecord::rotYaw).orElse(0.0f);
      float initPitch = recordOpt.map(CharacterRecord::rotPitch).orElse(0.0f);

      if (collisionService != null && properties.isCollisionEnabled()) {
        Optional<Float> groundedY = collisionService.findGroundedFloorY(zoneId, initX, initY, initZ);
        if (groundedY.isPresent() && Float.isFinite(groundedY.get())) {
          initY = groundedY.get();
        }
      }

      ZoneEntityState state = new ZoneEntityState(
        sessionId, characterId, zoneId,
        initX, initY, initZ,
        0.0f, 0.0f, 0.0f,
        initYaw, initPitch,
        0, currentTick.get(), ctx
      );

      recordOpt.ifPresent(r -> {
        state.setWorldId(r.worldId());
        state.setName(r.name());
        state.setMainJobId(r.mainJobId());
        state.setSubJobId(r.subJobId());
        state.setLevel((int) r.mainJobLevel());
        state.setLookType("equipped");
        state.setRaceId(r.raceId());
        state.setFaceId(r.faceId());
        state.setSizeId(r.sizeId());
      });

      spatialGrid.updatePosition(characterId, initX, initZ);
      return state;
    });
  }

  public void enqueueMovement(ChannelHandlerContext ctx, long sessionId, long characterId, PlayerMovementRequest req) {
    int newSize = movementQueueSize.incrementAndGet();
    if (newSize > MAX_MOVEMENT_QUEUE_SIZE) {
      movementQueueSize.decrementAndGet();
      log.warn("[ZONE-ENGINE] Movement queue capacity ({}) exceeded; dropping movement from Session #{} (Char #{})",
        MAX_MOVEMENT_QUEUE_SIZE, sessionId, characterId);
      return;
    }
    sessionToCharacter.putIfAbsent(sessionId, characterId);
    movementQueue.offer(new QueuedMovement(ctx, sessionId, characterId, req));
  }

  void tick() {
    try {
      Runnable cmd;
      while ((cmd = commandQueue.poll()) != null) {
        try {
          cmd.run();
        } catch (Throwable t) {
          log.error("[ZONE-ENGINE] Command queue task failed", t);
        }
      }
      long tickNumber = currentTick.incrementAndGet();

      processInboundMovements(tickNumber);
      patrolSimulation.tick(
          (float) TICK_INTERVAL_MS / 1000.0f,
          tickNumber,
          properties.getZoneId(),
          entities,
          spatialGrid,
          collisionService
      );
      ZoneAoIDispatcher.broadcastAoIDeltas(entities, spatialGrid, tickNumber);

      if (tickNumber % FLUSH_INTERVAL_TICKS == 0) {
        ZoneDatVolumeHelper.flushDirtyEntitiesAsync(
            entities.values(), transferTracker, dispatcher, characterRepository);
      }
    } catch (Throwable t) {
      log.error("[ZONE-ENGINE] Critical error in simulation tick", t);
    }
  }

  private void processInboundMovements(long tickNumber) {
    int currentZoneId = properties.getZoneId();

    if (!readyDeferredMovements.isEmpty()) {
      List<QueuedMovement> replay = new ArrayList<>(readyDeferredMovements);
      readyDeferredMovements.clear();
      for (QueuedMovement m : replay) {
        processSingleMovement(m, tickNumber, currentZoneId);
      }
    }

    QueuedMovement m;
    while ((m = movementQueue.poll()) != null) {
      movementQueueSize.decrementAndGet();
      processSingleMovement(m, tickNumber, currentZoneId);
    }
  }

  private void processSingleMovement(QueuedMovement m, long tickNumber, int currentZoneId) {
    PlayerMovementRequest req = m.request();
    long charId = m.characterId();
    long sid = m.sessionId();
    ChannelHandlerContext ctx = m.ctx();

    ZoneEntityState state = entities.get(charId);
    if (state == null) {
      deferUnloadedMovement(m, sid, charId, ctx);
      return;
    }

    state.setChannelContext(ctx);

    if (transferTracker.isTransferBlocking(charId)) {
      return;
    }

    if (!ZoneDatVolumeHelper.isFinite(req)) {
      log.warn("[ZONE-KINEMATICS] Rejected non-finite movement values from Char #{}", charId);
      ZoneAoIDispatcher.sendPlayerMovementResponse(ctx, sid, charId, state, tickNumber, req.clientTick(), true);
      return;
    }

    boolean zoneChanged = ZoneDatVolumeHelper.resetEntityForZoneOrTick(state, req, tickNumber, currentZoneId);
    float startX = state.getX();
    float startY = state.getY();
    float startZ = state.getZ();

    MovementStepResult step = evaluateMovementStep(
        charId, startX, startY, startZ, state.getTickDisplacement(), req, currentZoneId, zoneChanged);
    applyMovementOutcome(state, req, step, tickNumber);

    if (step.outcome() != MovementOutcome.REJECTED) {
      ZoneDatVolumeHelper.updateTriggers(triggerTracker, charId, state.getX(), state.getY(), state.getZ());
      if (tryTriggerZoneLineTransfer(ctx, sid, charId, state, startX, startY, startZ)) {
        return;
      }
    }

    spatialGrid.updatePosition(charId, state.getX(), state.getZ());
    ZoneAoIDispatcher.sendPlayerMovementResponse(ctx, sid, charId, state, tickNumber, req.clientTick(), step.outcome().isReconciled());
  }

  private void deferUnloadedMovement(QueuedMovement m, long sid, long charId, ChannelHandlerContext ctx) {
    if (!Long.valueOf(charId).equals(sessionToCharacter.get(sid))) {
      return;
    }
    List<QueuedMovement> pending = deferredMovements.computeIfAbsent(charId, k -> new ArrayList<>());
    if (pending.size() < MAX_DEFERRED_MOVEMENTS_PER_CHAR) {
      pending.add(m);
    } else {
      log.warn("[ZONE-ENGINE] Deferred movement queue full for Char #{}; dropping excess packet while loading", charId);
    }
    if (pendingLoads.add(charId)) {
      dispatchAsyncEntityLoad(sid, charId, ctx);
    }
  }

  private MovementStepResult evaluateMovementStep(
      long charId,
      float startX,
      float startY,
      float startZ,
      double currentTickDisplacement,
      PlayerMovementRequest req,
      int currentZoneId,
      boolean zoneChanged) {
    // Clamp horizontal (XZ) and vertical (Y) velocities independently; validate reported coordinates directly
    ZoneMovementValidator.ClampedVelocity clampedVel =
        ZoneMovementValidator.clampVelocity(req.vx(), req.vy(), req.vz());
    float vx = clampedVel.vx();
    float vy = clampedVel.vy();
    float vz = clampedVel.vz();

    float predX = req.x();
    float predY = req.y();
    float predZ = req.z();
    float tickDtSec = (float) TICK_INTERVAL_MS / 1000.0f;

    ZoneMovementValidator.DisplacementValidationResult dispVal =
        ZoneMovementValidator.validateDisplacement(
            startX, startY, startZ,
            predX, predY, predZ,
            currentTickDisplacement,
            tickDtSec);
    if (!zoneChanged && !dispVal.allowed()) {
      log.warn("[ZONE-KINEMATICS] Client #{} movement rejected ({}, horizDist={}, dy={}, tickHorizTotal={}). Reconciling.",
          charId, dispVal.reason(),
          String.format("%.2f", dispVal.horizontalDistance()),
          String.format("%.2f", dispVal.verticalDeltaY()),
          String.format("%.2f", currentTickDisplacement + dispVal.horizontalDistance()));
      return new MovementStepResult(MovementOutcome.REJECTED, startX, startY, startZ, vx, vy, vz, 0.0);
    }

    ZoneCollisionService.MovementValidationResult val = collisionService.validateAndClamp(
        currentZoneId,
        startX, startY, startZ,
        predX, predY, predZ,
        req.moveFlags());
    double actualHorizDist = ZoneMovementValidator.horizontalDistance(startX, startZ, val.x(), val.z());
    if (val.reconciled()) {
      log.debug("[ZONE-KINEMATICS] Client #{} movement reconciled: {}", charId, val.reason());
    }
    MovementOutcome outcome = val.reconciled() ? MovementOutcome.CLAMPED : MovementOutcome.ACCEPTED;
    return new MovementStepResult(outcome, val.x(), val.y(), val.z(), vx, vy, vz, actualHorizDist);
  }

  private void applyMovementOutcome(
      ZoneEntityState state,
      PlayerMovementRequest req,
      MovementStepResult step,
      long tickNumber) {
    switch (step.outcome()) {
      case ACCEPTED -> {
        state.setX(step.x());
        state.setY(step.y());
        state.setZ(step.z());
        state.setTickDisplacement(state.getTickDisplacement() + step.horizontalDisplacement());
        state.setVx(step.vx());
        state.setVy(step.vy());
        state.setVz(step.vz());
        state.setYaw(req.yaw());
        state.setPitch(req.pitch());
        state.setMoveFlags(req.moveFlags());
        state.setLastUpdatedTick(tickNumber);
        state.setDirty(true);
        state.setNetworkDirty(true);
      }
      case CLAMPED -> {
        state.setX(step.x());
        state.setY(step.y());
        state.setZ(step.z());
        state.setTickDisplacement(state.getTickDisplacement() + step.horizontalDisplacement());
        state.setYaw(req.yaw());
        state.setPitch(req.pitch());
        state.setMoveFlags(req.moveFlags());
        state.setLastUpdatedTick(tickNumber);
        state.setDirty(true);
        state.setNetworkDirty(true);
      }
      case REJECTED -> state.setLastUpdatedTick(tickNumber);
    }
  }

  private boolean tryTriggerZoneLineTransfer(
      ChannelHandlerContext ctx,
      long sid,
      long charId,
      ZoneEntityState state,
      float startX,
      float startY,
      float startZ) {
    if (transferTracker.isOnCooldown(charId)) {
      return false;
    }
    for (ZoneLineRecord line : cachedZoneLines) {
      if (FastMath3D.lineSegmentIntersectsObb(
          startX, startY, startZ,
          state.getX(), state.getY(), state.getZ(),
          line.centerX(), line.centerY(), line.centerZ(),
          line.extentX(), line.extentY(), line.extentZ(),
          line.rotationYaw())) {
        triggerZoneTransfer(ctx, sid, charId, state, line, startX, startY, startZ);
        return true;
      }
    }
    return false;
  }

  private void dispatchAsyncEntityLoad(long sid, long charId, ChannelHandlerContext ctx) {
    boolean dispatched = false;
    try {
      dispatcher.dispatch(() -> {
        boolean queuedCompletion = false;
        try {
          Optional<CharacterRecord> recordOpt = characterRepository.findById(charId);
          commandQueue.offer(() -> {
            pendingLoads.remove(charId);
            List<QueuedMovement> pending = deferredMovements.remove(charId);
            if (!Long.valueOf(charId).equals(sessionToCharacter.get(sid))) {
              log.debug("[ZONE-ENGINE] Skipping async registration for disconnected Session #{} (Char #{})", sid, charId);
              return;
            }
            applyEntityRegistration(sid, charId, ctx, recordOpt);
            if (pending != null && !pending.isEmpty()) {
              readyDeferredMovements.addAll(pending);
            }
          });
          queuedCompletion = true;
        } catch (Exception e) {
          log.error("[ZONE-ENGINE] Failed async character load for Char #{}: {}", charId, e.getMessage(), e);
        } finally {
          if (!queuedCompletion) {
            commandQueue.offer(() -> {
              pendingLoads.remove(charId);
              deferredMovements.remove(charId);
            });
          }
        }
      });
      dispatched = true;
    } finally {
      if (!dispatched) {
        pendingLoads.remove(charId);
        deferredMovements.remove(charId);
      }
    }
  }

  private void triggerZoneTransfer(
      ChannelHandlerContext ctx,
      long sid,
      long charId,
      ZoneEntityState state,
      ZoneLineRecord line,
      float startX,
      float startY,
      float startZ) {
    int sourceZoneId = properties.getZoneId();
    int targetZoneId = line.targetZoneId();
    log.info("[ZONE-LINE] Player #{} entered zone line '{}' (Zone #{} -> Zone #{}); requesting World-authoritative transfer",
      charId, line.name(), sourceZoneId, targetZoneId);

    float[] safeReturn = ZoneDatVolumeHelper.computeSafeReturnPosition(startX, startY, startZ, line);
    transferTracker.startTransfer(sid, charId, targetZoneId, safeReturn[0], safeReturn[1], safeReturn[2]);

    float destYaw = line.destYaw();
    float destPitch = line.destPitch();
    int fadeDurationMs = line.fadeDurationMs() > 0 ? line.fadeDurationMs() : 1000;

    ZoneTransferRequestControlMessage request = new ZoneTransferRequestControlMessage(
      sourceZoneId,
      targetZoneId,
      line.destX(),
      line.destY(),
      line.destZ(),
      destYaw,
      destPitch,
      fadeDurationMs
    );

    runOnChannelEventLoop(ctx, () -> {
      if (ctx != null && ctx.channel() != null && ctx.channel().isActive()) {
        ctx.channel().attr(SessionContext.SESSION_ID).set(sid);
        ctx.channel().attr(SessionContext.CHARACTER_ID).set(charId);
        ctx.writeAndFlush(request);
      }
    });
  }

  /**
   * Aborts an in-flight zone transfer (e.g. target zone offline/unreachable), clears transferPending,
   * pushes the player safely outside the trigger OBB, sends a reconciled movement response, and sets
   * a per-player cooldown to prevent immediate re-trigger loops.
   */
  public void abortZoneTransfer(long sessionId, long characterId, int targetZoneId, String reason) {
    commandQueue.offer(() -> {
      Optional<PendingTransferTracker.PendingTransfer> pendingOpt = transferTracker.abortTransfer(characterId);
      ZoneEntityState state = entities.get(characterId);
      if (state == null) {
        return;
      }

      pendingOpt.ifPresent(pending -> {
        state.setX(pending.safeX());
        state.setY(pending.safeY());
        state.setZ(pending.safeZ());
      });
      state.setVx(0.0f);
      state.setVy(0.0f);
      state.setVz(0.0f);
      state.setNetworkDirty(true);
      spatialGrid.updatePosition(characterId, state.getX(), state.getZ());

      log.info("[ZONE-LINE] Aborted transfer for Char #{} -> Zone #{} ({}); pushed to ({}, {}, {}) with {}ms cooldown",
        characterId, targetZoneId, reason, state.getX(), state.getY(), state.getZ(), ZONELINE_COOLDOWN_MS);

      ChannelHandlerContext ctx = state.getChannelContext();
      if (ctx != null && ctx.channel() != null && ctx.channel().isActive()) {
        ZoneAoIDispatcher.sendPlayerMovementResponse(ctx, sessionId, characterId, state, currentTick.get(), 0L, true);
      }
    });
  }

  public void removeEntityBySession(long sessionId) {
    removeEntityBySession(sessionId, false);
  }

  public void removeEntityBySession(long sessionId, boolean zoneTransfer) {
    commandQueue.offer(() -> {
      Long characterId = sessionToCharacter.remove(sessionId);
      if (characterId != null) {
        ZoneEntityState current = entities.get(characterId);
        if (current != null && current.getSessionId() != sessionId) {
          return;
        }
        deferredMovements.remove(characterId);
        transferTracker.clearCharacter(characterId);
        triggerTracker.removeEntity(characterId);
        ZoneEntityState state = entities.remove(characterId);
        spatialGrid.removeEntity(characterId);

        if (!zoneTransfer && state != null && state.isDirty() && !state.isNpc()) {
          CharacterStateSnapshot snapshot = new CharacterStateSnapshot(
            state.getCharacterId(),
            state.getZoneId(),
            state.getX(), state.getY(), state.getZ(),
            state.getYaw(), state.getPitch()
          );
          dispatcher.dispatch(() -> characterRepository.flushStateBatch(List.of(snapshot)));
        }
      }
    });
  }

  @PreDestroy
  public void stop() {
    log.info("[ZONE-ENGINE] Stopping simulation loop and persisting remaining states...");
    if (tickExecutor != null) {
      tickExecutor.shutdown();
      try {
        if (!tickExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
          log.warn("[ZONE-ENGINE] Simulation tick loop did not terminate within 2s; forcing shutdown");
          tickExecutor.shutdownNow();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        tickExecutor.shutdownNow();
      }
    }
    List<CharacterStateSnapshot> remaining = entities.values().stream()
      .filter(s -> !s.isNpc() && !transferTracker.hasPendingTransfer(s.getCharacterId()))
      .map(s -> new CharacterStateSnapshot(s.getCharacterId(), s.getZoneId(), s.getX(), s.getY(), s.getZ(), s.getYaw(), s.getPitch()))
      .toList();
    if (!remaining.isEmpty()) {
      characterRepository.flushStateBatch(remaining);
    }

    commandQueue.clear();
    movementQueue.clear();
    movementQueueSize.set(0);
    pendingLoads.clear();
    transferTracker.clearAll();
    deferredMovements.clear();
    readyDeferredMovements.clear();
    sessionToCharacter.clear();
    entities.clear();
    spatialGrid.clear();
    patrolSimulation.clear();
  }
}

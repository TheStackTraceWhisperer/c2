package catalyst.server.zone;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.MessageType;
import catalyst.server.config.ZoneServerProperties;
import catalyst.server.core.AbstractBackendServer;
import catalyst.server.core.SessionContext;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.handler.SessionDisconnectedHandler;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.protocol.zone.PlayerMovementRequest;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import catalyst.server.zone.engine.ZoneSimulationEngine;
import catalyst.server.zone.handler.PlayerMovementRequestHandler;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

@Slf4j
@Context
@Requires(env = "zone")
public class ZoneServer extends AbstractBackendServer {

  private final PlayerMovementRequestHandler movementHandler;
  private final SessionDisconnectedHandler sessionDisconnectedHandler;
  private final ZoneSimulationEngine simulationEngine;

  public ZoneServer(
    ZoneServerProperties properties,
    PlayerMovementRequestHandler movementHandler,
    SessionDisconnectedHandler sessionDisconnectedHandler,
    ZoneSimulationEngine simulationEngine) {
    super("ZONE-" + properties.getZoneId(), properties.getHost(), properties.getPort());
    this.movementHandler = movementHandler;
    this.sessionDisconnectedHandler = sessionDisconnectedHandler;
    this.simulationEngine = simulationEngine;
  }

  @PostConstruct
  public void init() throws Exception {
    router.register(MessageType.PLAYER_MOVEMENT_REQUEST, movementHandler);
    router.register(MessageType.SESSION_DISCONNECTED, sessionDisconnectedHandler);
    router.register(MessageType.CTRL_ZONE_TRANSFER_ABORTED, (ctx, msg) -> {
      ZoneTransferAbortedControlMessage aborted = (ZoneTransferAbortedControlMessage) msg;
      Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
      Long characterId = ctx.channel().attr(SessionContext.CHARACTER_ID).get();
      if (sessionId != null && characterId != null) {
        simulationEngine.abortZoneTransfer(sessionId, characterId, aborted.targetZoneId(), aborted.reason());
      }
    });

    sessionDisconnectedHandler.onDisconnect(event -> {
      log.info("[ZONE-SERVER] Evicting entity for disconnected Session #{} (zoneTransfer={})",
        event.sessionId(), event.zoneTransfer());
      simulationEngine.removeEntityBySession(event.sessionId(), event.zoneTransfer());
    });

    start();
  }

  @Override
  protected void warmupCodecs() {
    super.warmupCodecs();
    var fory = ForySerializationProvider.get();
    fory.deserialize(fory.serialize(new PlayerMovementRequest(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0, 0L)));
    fory.deserialize(fory.serialize(new PlayerMovementResponse(0L, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0, 0L, 0L, false)));
    fory.deserialize(fory.serialize(new ZoneStateDeltaMessage(0L, List.of(), List.of(), List.of())));
    fory.deserialize(fory.serialize(new ZoneTransferNotification(0, "", 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    fory.deserialize(fory.serialize(new ZoneTransferRejectedNotification(0, ZoneTransferRejectedNotification.ZONE_UNAVAILABLE, "warmup")));
    fory.deserialize(fory.serialize(new WorldWarpRequest(0)));

    var backendFory = BackendForySerializationProvider.get();
    backendFory.deserialize(backendFory.serialize(new SetSessionZoneControlMessage(0, "", 0)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferRequestControlMessage(0, 0, 0f, 0f, 0f, 0f, 0f, 1000)));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferAbortedControlMessage(0, 0, "warmup")));
    backendFory.deserialize(backendFory.serialize(new ZoneTransferFailedControlMessage(0, 0, "warmup")));
  }
}

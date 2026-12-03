package com.example.world;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.protocol.MessageType;
import com.example.config.WorldServerProperties;
import com.example.server.AbstractBackendServer;
import com.example.server.codec.BackendForySerializationProvider;
import com.example.server.concurrent.VirtualThreadTaskDispatcher;
import com.example.server.handler.SessionDisconnectedHandler;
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
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Context
@Requires(env = "world")
public class WorldServer extends AbstractBackendServer {

  @Getter
  @Value("${app.world.realm-id:1}")
  private int realmId;

  private final ZoneRegistry zoneRegistry;
  private final WorldSessionRegistry sessionRegistry;
  private final JoinWorldRequestHandler joinWorldHandler;
  private final SessionDisconnectedHandler sessionDisconnectedHandler;
  private final SpawnCoordinateResolver spawnResolver;
  private final ZoneTransferCoordinator transferCoordinator;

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
    this.joinWorldHandler = joinWorldHandler;
    this.sessionDisconnectedHandler = sessionDisconnectedHandler;
    this.spawnResolver = new SpawnCoordinateResolver(zoneLineRepository);
    this.transferCoordinator = new ZoneTransferCoordinator(
      this.realmId,
      zoneRegistry,
      sessionRegistry,
      characterRepository,
      dispatcher,
      this.spawnResolver
    );
  }

  @PostConstruct
  public void init() throws Exception {
    registerHandlers();

    log.info("[WORLD-SERVER] Booting World Coordinator for Realm #{}. Loading zone topology from database...", realmId);
    zoneRegistry.refreshFromDatabase(realmId);
    spawnResolver.loadTargetZoneDefaultSpawns();

    start();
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
      transferCoordinator.clearRollback(e.sessionId());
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
    transferCoordinator.transferPlayer(sessionId, characterId, targetZoneId);
  }

  void handleZoneTransferRequest(ChannelHandlerContext ctx, ZoneTransferRequestControlMessage req) {
    transferCoordinator.handleZoneTransferRequest(ctx, req);
  }

  void handleWorldWarpRequest(ChannelHandlerContext ctx, WorldWarpRequest req) {
    transferCoordinator.handleWorldWarpRequest(ctx, req);
  }

  void handleZoneTransferFailed(ChannelHandlerContext ctx, ZoneTransferFailedControlMessage msg) {
    transferCoordinator.handleZoneTransferFailed(ctx, msg);
  }
}

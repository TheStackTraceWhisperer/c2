package catalyst.client.sdk.session;

import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.MessageType;
import catalyst.protocol.lobby.CharacterListResponse;
import catalyst.protocol.lobby.CreateCharacterResponse;
import catalyst.protocol.lobby.SelectCharacterResponse;
import catalyst.protocol.login.LoginResponse;
import catalyst.protocol.login.ReconnectResponse;
import catalyst.protocol.login.TokenRefreshResponse;
import catalyst.protocol.world.JoinWorldResponse;
import catalyst.protocol.world.ZoneTransferNotification;
import catalyst.protocol.world.ZoneTransferRejectedNotification;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import lombok.extern.slf4j.Slf4j;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Package-private inbound packet router, alert dispatcher, and zone-transfer guard
 * extracted from {@link ClientSession}.
 */
@Slf4j
final class ClientInboundPacketRouter {

    private final ClientState clientState;
    private final ClientZoneTransitions zoneTransitions;
    private final BiConsumer<Long, String> refreshCharactersAction;
    private final Supplier<BiConsumer<String, Boolean>> alertListenerSupplier;
    private final ClientReconnectManager reconnectManager;
    private final ClientTokenRefresher tokenRefresher;

    ClientInboundPacketRouter(
            ClientState clientState,
            ClientZoneTransitions zoneTransitions,
            BiConsumer<Long, String> refreshCharactersAction,
            Supplier<BiConsumer<String, Boolean>> alertListenerSupplier,
            ClientReconnectManager reconnectManager,
            ClientTokenRefresher tokenRefresher
    ) {
        this.clientState = clientState;
        this.zoneTransitions = zoneTransitions;
        this.refreshCharactersAction = refreshCharactersAction;
        this.alertListenerSupplier = alertListenerSupplier;
        this.reconnectManager = reconnectManager;
        this.tokenRefresher = tokenRefresher;
    }

    void registerHandlers(QuicClient quicClient, Consumer<Object> dispatcher) {
        short[] inboundTypes = {
                MessageType.LOGIN_RESPONSE,
                MessageType.RECONNECT_RESPONSE,
                MessageType.TOKEN_REFRESH_RESPONSE,
                MessageType.CHARACTER_LIST_RESPONSE,
                MessageType.CREATE_CHARACTER_RESPONSE,
                MessageType.SELECT_CHARACTER_RESPONSE,
                MessageType.JOIN_WORLD_RESPONSE,
                MessageType.PONG,
                MessageType.GATEWAY_ERROR_RESPONSE,
                MessageType.ZONE_STATE_DELTA_BROADCAST,
                MessageType.PLAYER_MOVEMENT_RESPONSE,
                MessageType.ZONE_TRANSFER_NOTIFICATION,
                MessageType.ZONE_TRANSFER_REJECTED
        };
        for (short type : inboundTypes) {
            quicClient.on(type, (ctx, packet) -> dispatcher.accept(packet));
        }
    }

    void dispatch(Object packet, Consumer<Object> packetListener) {
        if (routeIfAccepted(packet) && packetListener != null) {
            packetListener.accept(packet);
        }
    }

    boolean routeIfAccepted(Object packet) {
        if (zoneTransitions.isTransitionInProgress()
                && (packet instanceof PlayerMovementResponse || packet instanceof ZoneStateDeltaMessage)) {
            log.debug("ClientSession -> Dropping stale {} during zone transition to Zone #{}",
                    packet.getClass().getSimpleName(), zoneTransitions.getExpectedZoneId());
            return false;
        }
        switch (packet) {
            case LoginResponse resp -> onLoginResponse(resp);
            case ReconnectResponse resp -> onReconnectResponse(resp);
            case TokenRefreshResponse resp -> tokenRefresher.onTokenRefreshResponse(resp, System.currentTimeMillis());
            case CharacterListResponse resp -> onCharacterListResponse(resp);
            case CreateCharacterResponse resp -> onCharacterCreateResponse(resp);
            case SelectCharacterResponse resp -> onCharacterSelectResponse(resp);
            case JoinWorldResponse resp -> onJoinWorldResponse(resp);
            case PongMessage resp -> clientState.updateLatency(Math.max(0, System.currentTimeMillis() - resp.timestamp()));
            case GatewayErrorResponse err -> onErrorResponse(err);
            case ZoneStateDeltaMessage delta -> clientState.applyZoneStateDelta(delta);
            case PlayerMovementResponse moveResp -> clientState.setLastServerTick(moveResp.serverTick());
            case ZoneTransferNotification transfer -> onZoneTransfer(transfer);
            case ZoneTransferRejectedNotification rejected -> onZoneTransferRejected(rejected);
            default -> log.warn("Unhandled wire packet: {}", packet.getClass().getSimpleName());
        }
        return true;
    }

    private void onZoneTransfer(ZoneTransferNotification transfer) {
        log.info("ClientSession -> ZoneTransferNotification queued for fade swap: targetZoneId={}, spawn=({}, {}, {}), yaw={}, fadeMs={}",
                transfer.targetZoneId(), transfer.spawnX(), transfer.spawnY(), transfer.spawnZ(),
                transfer.spawnYaw(), transfer.fadeDurationMs());
        zoneTransitions.begin(transfer.targetZoneId());
    }

    private void onZoneTransferRejected(ZoneTransferRejectedNotification rejected) {
        zoneTransitions.cancel();
        String msg = (rejected.message() != null && !rejected.message().isBlank())
                ? rejected.message()
                : "Zone #" + rejected.targetZoneId() + " is currently unavailable";
        clientState.setLastErrorMessage(msg);
        log.warn("ClientSession -> Zone transfer rejected (zoneId={}, reason={}): {}",
                rejected.targetZoneId(), rejected.reasonCode(), msg);
        notifyAlert(msg, true);
    }

    private void notifyAlert(String message, boolean error) {
        BiConsumer<String, Boolean> listener = alertListenerSupplier != null ? alertListenerSupplier.get() : null;
        if (listener != null && message != null && !message.isBlank()) {
            listener.accept(message, error);
        }
    }

    private void onLoginResponse(LoginResponse resp) {
        if (resp.success()) {
            clientState.setAccountId(resp.accountId());
            clientState.setAuthToken(resp.token());
            clientState.setLastErrorMessage("");
            clientState.setConnectionState(ClientConnectionState.AUTHENTICATED);
            tokenRefresher.recordTokenIssued(System.currentTimeMillis());
            log.info("ClientSession -> AUTHENTICATED accountId={}", resp.accountId());
        } else {
            String msg = resp.errorMessage() != null ? resp.errorMessage() : "Authentication failed";
            clientState.setLastErrorMessage(msg);
            clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
            log.warn("ClientSession -> AUTH_FAILED: {}", msg);
        }
    }

    private void onReconnectResponse(ReconnectResponse resp) {
        if (resp.success()) {
            clientState.setAccountId(resp.accountId());
            clientState.setLastErrorMessage("");
            clientState.setSelectedCharacterId(resp.characterId() > 0L ? resp.characterId() : null);
            clientState.setConnectionState(resp.characterId() > 0L
                    ? ClientConnectionState.IN_WORLD
                    : ClientConnectionState.AUTHENTICATED);
            log.info("ClientSession -> RECONNECT succeeded accountId={}, characterId={}",
                    resp.accountId(), resp.characterId());
        } else {
            String msg = resp.errorMessage() != null ? resp.errorMessage() : "Reconnection failed";
            clientState.setLastErrorMessage(msg);
            clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
            log.warn("ClientSession -> RECONNECT rejected: {}", msg);
        }
        reconnectManager.onReconnectResponse(resp);
    }

    private void onCharacterListResponse(CharacterListResponse resp) {
        clientState.updateCharacters(resp.characters());
        clientState.setLastErrorMessage("");
        if (clientState.getSelectedCharacterId() == null) {
            clientState.setConnectionState(ClientConnectionState.IN_LOBBY);
        }
        log.info("ClientSession -> Received {} characters", clientState.getCharacters().size());
    }

    private void onCharacterCreateResponse(CreateCharacterResponse resp) {
        if (resp.success()) {
            clientState.setLastErrorMessage("");
            clientState.setConnectionState(ClientConnectionState.IN_LOBBY);
            log.info("ClientSession -> Character created id={}", resp.characterId());
            refreshCharactersAction.accept(clientState.getAccountId(), clientState.getAuthToken());
        } else {
            clientState.setLastErrorMessage(resp.errorMessage());
            log.warn("ClientSession -> Character creation failed: {}", resp.errorMessage());
        }
    }

    private void onCharacterSelectResponse(SelectCharacterResponse resp) {
        if (resp.success()) {
            zoneTransitions.reset();
            clientState.resetZoneSession();
            clientState.setSelectedCharacterId(resp.characterId());
            clientState.setLastErrorMessage("");
            clientState.setConnectionState(ClientConnectionState.IN_WORLD);
            log.info("ClientSession -> Character selected id={}", resp.characterId());
        } else {
            clientState.setLastErrorMessage(resp.errorMessage());
            log.warn("ClientSession -> Character selection failed: {}", resp.errorMessage());
        }
    }

    private void onJoinWorldResponse(JoinWorldResponse resp) {
        if (resp.success()) {
            zoneTransitions.markBoundZone(resp.initialZoneId());
            clientState.clearRemoteEntities();
            clientState.setCurrentZoneId(resp.initialZoneId());
            clientState.setLastErrorMessage("");
            clientState.setConnectionState(ClientConnectionState.IN_ZONE);
            log.info("ClientSession -> IN_ZONE zoneId={}", resp.initialZoneId());
        } else {
            zoneTransitions.cancel();
            clientState.setLastErrorMessage(resp.errorMessage());
            clientState.setConnectionState(ClientConnectionState.IN_WORLD);
            log.error("ClientSession -> Join world failed: {}", resp.errorMessage());
        }
    }

    private void onErrorResponse(GatewayErrorResponse err) {
        clientState.setLastErrorCode(err.errorCode());
        clientState.setLastErrorMessage(err.message());
        log.error("ClientSession -> Gateway error code={}, msg={}", err.errorCode(), err.message());
        zoneTransitions.cancel();
        if (err.errorCode() == GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE) {
            String msg = (err.message() != null && !err.message().isBlank())
                    ? err.message()
                    : "Requested service is temporarily unavailable";
            notifyAlert(msg, true);
        } else {
            clientState.setConnectionState(ClientConnectionState.DISCONNECTED);
        }
    }
}

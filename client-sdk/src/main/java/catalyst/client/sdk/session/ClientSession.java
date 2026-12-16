package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientCallback;
import catalyst.client.sdk.ClientConfiguration;
import catalyst.client.sdk.net.QuicClient;
import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.lobby.CharacterListRequest;
import catalyst.protocol.lobby.CreateCharacterRequest;
import catalyst.protocol.lobby.SelectCharacterRequest;
import catalyst.protocol.login.LoginRequest;
import catalyst.protocol.world.JoinWorldRequest;
import catalyst.protocol.world.WorldWarpRequest;
import catalyst.protocol.zone.PlayerMovementRequest;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Stateful headless client session managing transport lifecycle, inbound routing,
 * and deterministic stepping support via {@link ClientStepRunner}.
 */
@Slf4j
@Singleton
public class ClientSession implements ClientCallback {

    private final QuicClient quicClient;
    @Getter private final ClientState clientState;
    @Getter private final ClientZoneTransitions zoneTransitions;
    private final ClientInboundPacketRouter inboundRouter;
    private final ClientOutboundSender outboundSender;
    private final Queue<Object> inboundQueue = new ConcurrentLinkedQueue<>();

    @Setter private volatile Executor callbackExecutor = Runnable::run;
    @Setter private volatile Consumer<Object> packetListener = pkt -> {};
    @Setter private volatile BiConsumer<String, Boolean> alertListener;
    @Setter private volatile boolean bufferedInbound = false;
    @Setter private volatile LongConsumer stepTickHook;

    @Inject
    public ClientSession(
            QuicClient quicClient,
            ClientState clientState,
            ClientConfiguration clientConfiguration
    ) {
        this.quicClient = quicClient;
        this.clientState = clientState;
        this.zoneTransitions = new ClientZoneTransitions(clientState);
        this.inboundRouter = new ClientInboundPacketRouter(
                clientState, zoneTransitions, this::sendCharacterList, () -> this.alertListener);
        this.outboundSender = new ClientOutboundSender(
                quicClient, clientState, clientConfiguration, () -> this.callbackExecutor);
    }

    @PostConstruct
    public void init() {
        inboundRouter.registerHandlers(quicClient, this::onPacketReceived);
    }

    @PreDestroy
    public void shutdown() {
        outboundSender.shutdown();
    }

    @Override
    public void onPacketReceived(Object packet) {
        if (packet == null) {
            return;
        }
        if (bufferedInbound) {
            inboundQueue.offer(packet);
            return;
        }
        Executor executor = this.callbackExecutor;
        Executor target = executor != null ? executor : Runnable::run;
        target.execute(() -> inboundRouter.dispatch(packet, this.packetListener));
    }

    /** Drains queued inbound packets and ticks attached keepalive when in stepped mode. */
    public void step(float dtSeconds, long nowMs) {
        Object packet;
        while ((packet = inboundQueue.poll()) != null) {
            inboundRouter.dispatch(packet, this.packetListener);
        }
        LongConsumer hook = this.stepTickHook;
        if (hook != null) {
            hook.accept(nowMs);
        }
    }

    public void connect(String host, int port) throws Exception {
        outboundSender.connect(host, port);
    }

    public boolean isConnected() {
        return outboundSender.isConnected();
    }

    public void sendLogin(String username, String password) {
        clientState.setConnectionState(ClientConnectionState.CONNECTING);
        clientState.setLastErrorMessage("");
        outboundSender.sendPacket(new LoginRequest(username, password));
    }

    public void sendCharacterList(long accountId, String authToken) {
        outboundSender.sendPacket(new CharacterListRequest(accountId, authToken));
    }

    public void sendCharacterCreate(String authToken, int worldId, String name,
                                    short raceId, short gender, short faceId,
                                    short hairId, short sizeId, short nationId, short mainJobId) {
        outboundSender.sendPacket(new CreateCharacterRequest(
                authToken, worldId, name, raceId, gender, faceId, hairId, sizeId, nationId, mainJobId
        ));
    }

    public void sendCharacterSelect(String authToken, long characterId) {
        outboundSender.sendPacket(new SelectCharacterRequest(authToken, characterId));
    }

    public void sendCharacterDelete(long characterId) {
        log.warn("ClientSession -> Character deletion requested for id={}, but deletion is not yet supported by server", characterId);
        clientState.setLastErrorMessage("Character deletion is not yet supported by server");
    }

    public void sendPlay(String authToken) {
        outboundSender.sendPacket(new JoinWorldRequest(authToken));
    }

    public void sendWorldWarpRequest(int targetZoneId) {
        outboundSender.sendPacket(new WorldWarpRequest(targetZoneId));
    }

    public void sendMovement(float x, float y, float z, float vx, float vy, float vz, float yaw, float pitch, int moveFlags, long clientTick) {
        outboundSender.sendPacket(new PlayerMovementRequest(x, y, z, vx, vy, vz, yaw, pitch, moveFlags, clientTick));
    }

    public void sendPing(long timestamp, String message) {
        outboundSender.sendPacket(new PingMessage(timestamp, message));
    }

    public void sendLogout() {
        inboundQueue.clear();
        zoneTransitions.reset();
        outboundSender.logoutClose();
    }
}

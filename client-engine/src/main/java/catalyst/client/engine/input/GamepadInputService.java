package catalyst.client.engine.input;

import catalyst.client.engine.service.EngineService;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Engine service that polls connected gamepads/joysticks each frame, applies radial deadzone
 * + smooth response curves, guards against the Linux {@code evdev}/{@code xpad} untouched-zero
 * trigger quirk, computes per-frame button rising edges, and tracks hot-plug connect/disconnect events.
 */
@Slf4j
@Singleton
public class GamepadInputService implements EngineService {

    public static final int EXECUTION_ORDER = Integer.MIN_VALUE + 4;
    private static final int MAX_HOTPLUG_EVENTS = 32;

    private final GamepadBackend backend;
    private final Deque<String> hotPlugEvents = new ArrayDeque<>(MAX_HOTPLUG_EVENTS);

    private volatile GamepadSnapshot currentSnapshot = GamepadSnapshot.DISCONNECTED;
    private volatile String lastConnectionEvent = "";

    private int activeJoystickId = -1;
    private String activeDeviceName = "";
    private boolean activeMapped = false;

    private boolean leftTriggerActivated = false;
    private boolean rightTriggerActivated = false;

    private boolean prevJumpPressed = false;
    private boolean prevCameraResetPressed = false;
    private boolean prevToggleMapPressed = false;
    private boolean prevToggleEquipDebugPressed = false;

    @Inject
    public GamepadInputService(GamepadBackend backend) {
        this.backend = backend;
    }

    @Override
    public int executionOrder() {
        return EXECUTION_ORDER;
    }

    @Override
    public void start() {
        backend.initialize(this::onJoystickConnectionEvent);
        update();
    }

    @Override
    public void update() {
        GamepadBackend.RawPollData raw = backend.poll(activeJoystickId);
        if (raw == null) {
            handleDisconnectedPoll();
            return;
        }
        syncActiveDevice(raw);
        buildAndPublishSnapshot(raw);
    }

    private void handleDisconnectedPoll() {
        if (activeJoystickId >= 0) {
            recordDisconnect(activeJoystickId, activeDeviceName);
            clearActiveControllerState();
        }
        currentSnapshot = GamepadSnapshot.DISCONNECTED;
    }

    private void syncActiveDevice(GamepadBackend.RawPollData raw) {
        String resolvedName = (raw.name() != null && !raw.name().isBlank()) ? raw.name() : null;
        if (raw.joystickId() != activeJoystickId) {
            if (activeJoystickId >= 0) {
                recordDisconnect(activeJoystickId, activeDeviceName);
            }
            resetInputTracking();
            activeJoystickId = raw.joystickId();
            activeDeviceName = resolvedName != null ? resolvedName : ("Controller #" + (activeJoystickId + 1));
            activeMapped = raw.mappedGamepad();
            recordConnect(activeJoystickId, activeDeviceName, activeMapped);
            return;
        }
        if (resolvedName != null) {
            activeDeviceName = resolvedName;
        }
        activeMapped = raw.mappedGamepad();
    }

    private void buildAndPublishSnapshot(GamepadBackend.RawPollData raw) {
        GamepadMath.Stick2D move = GamepadMath.processStick(raw.leftX(), raw.leftY());
        GamepadMath.Stick2D look = GamepadMath.processStick(raw.rightX(), raw.rightY());

        leftTriggerActivated = GamepadMath.isTriggerActivated(raw.leftTrigger(), leftTriggerActivated);
        rightTriggerActivated = GamepadMath.isTriggerActivated(raw.rightTrigger(), rightTriggerActivated);
        float leftTrigger = GamepadMath.normalizeTrigger(raw.leftTrigger(), leftTriggerActivated);
        float rightTrigger = GamepadMath.normalizeTrigger(raw.rightTrigger(), rightTriggerActivated);

        boolean jumpJustPressed = raw.jumpPressed() && !prevJumpPressed;
        boolean cameraResetJustPressed = raw.cameraResetPressed() && !prevCameraResetPressed;
        boolean toggleMapJustPressed = raw.toggleMapPressed() && !prevToggleMapPressed;
        boolean toggleEquipDebugJustPressed = raw.toggleEquipDebugPressed() && !prevToggleEquipDebugPressed;

        prevJumpPressed = raw.jumpPressed();
        prevCameraResetPressed = raw.cameraResetPressed();
        prevToggleMapPressed = raw.toggleMapPressed();
        prevToggleEquipDebugPressed = raw.toggleEquipDebugPressed();

        currentSnapshot = new GamepadSnapshot(
                true, activeJoystickId, activeDeviceName, activeMapped,
                move.x(), move.y(), look.x(), look.y(), leftTrigger, rightTrigger,
                raw.jumpPressed(), jumpJustPressed, raw.zoomIn(), raw.zoomOut(),
                cameraResetJustPressed, raw.strafeLeft(), raw.strafeRight(),
                toggleMapJustPressed, toggleEquipDebugJustPressed
        );
    }

    @Override
    public void stop() {
        backend.dispose();
        clearActiveControllerState();
        currentSnapshot = GamepadSnapshot.DISCONNECTED;
    }

    public GamepadSnapshot getSnapshot() {
        return currentSnapshot;
    }

    public String getLastConnectionEvent() {
        return lastConnectionEvent;
    }

    public List<String> drainHotPlugEvents() {
        synchronized (hotPlugEvents) {
            if (hotPlugEvents.isEmpty()) {
                return List.of();
            }
            List<String> drained = new ArrayList<>(hotPlugEvents);
            hotPlugEvents.clear();
            return drained;
        }
    }

    private void onJoystickConnectionEvent(int joystickId, boolean connected) {
        if (!connected && joystickId == activeJoystickId) {
            recordDisconnect(activeJoystickId, activeDeviceName);
            clearActiveControllerState();
            currentSnapshot = GamepadSnapshot.DISCONNECTED;
        } else if (connected) {
            log.info("GLFW joystick hot-plug connect event: slot={}", joystickId + 1);
        }
    }

    private void recordConnect(int joystickId, String name, boolean mapped) {
        String event = String.format(
                "Controller connected: %s [%s] (slot %d)",
                name,
                mapped ? "mapped" : "raw",
                joystickId + 1
        );
        log.info(event);
        pushHotPlugEvent(event);
    }

    private void recordDisconnect(int joystickId, String name) {
        String label = (name == null || name.isBlank()) ? ("Controller #" + (joystickId + 1)) : name;
        String event = String.format("Controller disconnected: %s (slot %d)", label, joystickId + 1);
        log.info(event);
        pushHotPlugEvent(event);
    }

    private void pushHotPlugEvent(String event) {
        lastConnectionEvent = event;
        synchronized (hotPlugEvents) {
            if (hotPlugEvents.size() >= MAX_HOTPLUG_EVENTS) {
                hotPlugEvents.removeFirst();
            }
            hotPlugEvents.addLast(event);
        }
    }

    private void clearActiveControllerState() {
        activeJoystickId = -1;
        activeDeviceName = "";
        activeMapped = false;
        resetInputTracking();
    }

    private void resetInputTracking() {
        leftTriggerActivated = false;
        rightTriggerActivated = false;
        prevJumpPressed = false;
        prevCameraResetPressed = false;
        prevToggleMapPressed = false;
        prevToggleEquipDebugPressed = false;
    }
}

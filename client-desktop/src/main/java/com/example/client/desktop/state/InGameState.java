package com.example.client.desktop.state;

import com.example.asset.config.FfxiPathConfig;
import com.example.asset.interaction.ZoneInteraction;
import com.example.asset.interaction.ZoneInteractionParser;
import com.example.client.desktop.camera.Camera;
import com.example.client.desktop.capture.RenderDocCapture;
import com.example.client.desktop.capture.ScreenshotCapture;
import com.example.client.desktop.concurrent.TaskScheduler;
import com.example.client.desktop.engine.services.state.ApplicationState;
import com.example.client.desktop.engine.services.state.ApplicationStateService;
import com.example.client.desktop.engine.services.window.WindowService;
import com.example.client.desktop.input.GamepadInputService;
import com.example.client.desktop.input.GamepadSnapshot;
import com.example.client.desktop.input.MovementInputHandler;
import com.example.client.desktop.net.DesktopKeepAliveService;
import com.example.client.desktop.net.DesktopNetworkAdapter;
import com.example.client.desktop.scene.SceneActor;
import com.example.client.desktop.scene.SceneCamera;
import com.example.client.desktop.scene.WorldScene;
import com.example.client.desktop.ui.DebugLogPanel;
import com.example.client.desktop.ui.EquipmentDebugPanel;
import com.example.client.desktop.ui.InGamePanel;
import com.example.client.desktop.ui.ScreenFader;
import com.example.client.desktop.ui.map.InGameMapPanel;
import com.example.client.desktop.ui.radar.WorldRadarPanel;
import com.example.client.desktop.util.ZoneNameRegistry;
import com.example.client.state.ClientConnectionState;
import com.example.client.state.ClientState;
import com.example.common.dto.PongMessage;
import com.example.common.protocol.MovementFlags;
import com.example.common.time.VanadielTime;
import com.example.world.dto.ZoneTransferNotification;
import com.example.zone.dto.PlayerMovementResponse;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import com.ffxi.viewer.environment.WeatherPreset;
import imgui.ImGui;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Prototype;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.List;

/**
 * Production gameplay application state.
 * Orchestrates player input (keyboard + gamepad), network replication, UI overlays,
 * equipment/emote debugging, and delegates 3D rendering and scene hierarchy to
 * {@link WorldScene}, {@link RemoteActorSynchronizer}, and {@link InGameHudOverlay}.
 */
@Slf4j
@Prototype
public class InGameState implements ApplicationState {

    private final InGamePanel panel;
    private final WorldRadarPanel radarPanel;
    private final DebugLogPanel debugLog;
    private final DesktopKeepAliveService keepAlive;
    private final ClientState clientState;
    private final DesktopNetworkAdapter networkAdapter;
    private final ApplicationStateService stateService;
    private final WindowService windowService;
    private final MovementInputHandler movementHandler;
    private final Camera camera;
    private final BeanProvider<UnauthenticatedState> unauthProvider;
    private final BeanProvider<AuthenticatedState> authProvider;
    private final BeanProvider<CharacterSelectedState> selectedProvider;
    private final InGameMapPanel inGameMapPanel;
    private final GamepadInputService gamepadService;
    private final TaskScheduler taskScheduler;
    private final EquipmentDebugPanel equipmentDebugPanel;

    private long accountId;
    private long characterId;
    private String characterName;
    private int currentZoneId;
    private long keepaliveIntervalMs;
    private boolean active = false;
    private boolean localPreviewActive = false;

    private final ScreenFader screenFader = new ScreenFader();
    private final WorldScene worldScene;
    private final InGameHudOverlay hudOverlay = new InGameHudOverlay();

    @Inject
    public InGameState(
            InGamePanel panel,
            WorldRadarPanel radarPanel,
            DebugLogPanel debugLog,
            DesktopKeepAliveService keepAlive,
            ClientState clientState,
            DesktopNetworkAdapter networkAdapter,
            ApplicationStateService stateService,
            WindowService windowService,
            MovementInputHandler movementHandler,
            Camera camera,
            BeanProvider<UnauthenticatedState> unauthProvider,
            BeanProvider<AuthenticatedState> authProvider,
            BeanProvider<CharacterSelectedState> selectedProvider,
            InGameMapPanel inGameMapPanel,
            GamepadInputService gamepadService,
            TaskScheduler taskScheduler,
            EquipmentDebugPanel equipmentDebugPanel
    ) {
        this.panel = panel;
        this.radarPanel = radarPanel;
        this.debugLog = debugLog;
        this.keepAlive = keepAlive;
        this.clientState = clientState;
        this.networkAdapter = networkAdapter;
        this.stateService = stateService;
        this.windowService = windowService;
        this.movementHandler = movementHandler;
        this.camera = camera;
        this.unauthProvider = unauthProvider;
        this.authProvider = authProvider;
        this.selectedProvider = selectedProvider;
        this.inGameMapPanel = inGameMapPanel;
        this.gamepadService = gamepadService;
        this.taskScheduler = taskScheduler;
        this.equipmentDebugPanel = equipmentDebugPanel;
        this.worldScene = (camera instanceof SceneCamera sceneCam)
                ? new WorldScene(sceneCam)
                : new WorldScene();
    }

    private boolean f1Pressed = false;
    private boolean f2Pressed = false;
    private boolean f3Pressed = false;
    private boolean f4Pressed = false;
    private boolean f5Pressed = false;
    private boolean f11Pressed = false;
    private boolean f12Pressed = false;
    private boolean mKeyPressed = false;
    private boolean pendingScreenshotCapture = false;
    private boolean pendingRenderDocCapture = false;
    private List<ZoneInteraction> zoneInteractions = List.of();
    private ZoneInteraction activeZoneline = null;

    private boolean showVisualZone = true;
    private boolean showCharacterModels = true;
    private boolean showCollisionCylinders = false;
    private boolean wireframe = false;

    public void init(long accountId, long characterId, String characterName, int zoneId, long keepaliveIntervalMs) {
        this.accountId = accountId;
        this.characterId = characterId;
        this.characterName = characterName;
        this.currentZoneId = zoneId;
        this.keepaliveIntervalMs = keepaliveIntervalMs;

        panel.setContext(characterName, Long.toString(characterId));
        debugLog.log("Entered zone " + zoneId + " as " + characterName);
    }

    @Override
    public void onEnter() {
        active = true;
        localPreviewActive = false;
        clientState.clearRemoteEntities();
        keepAlive.start(Long.toString(characterId), keepaliveIntervalMs);
        movementHandler.resetForZoneTransition(
                clientState.getX(), clientState.getY(), clientState.getZ(),
                clientState.getYaw(), clientState.getPitch()
        );
        camera.setTarget(clientState.getX(), clientState.getY(), clientState.getZ());
        panel.setShowZoneLines(worldScene.isRenderZoneLines());

        networkAdapter.setAlertListener((message, isError) -> taskScheduler.runOnMainThread(() -> {
            if (!active) {
                return;
            }
            boolean error = Boolean.TRUE.equals(isError);
            hudOverlay.showAlert(message, error);
            debugLog.log((error ? "[ALERT] " : "[NOTICE] ") + message);
        }));

        long handle = windowService.getHandle();
        if (handle != 0L) {
            initRenderers();
        }

        if (clientState.getX() == 0.0f && clientState.getY() == 0.0f && clientState.getZ() == 0.0f) {
            networkAdapter.sendMovement(
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f, 0.0f,
                    0.0f, 0.0f,
                    MovementFlags.IDLE,
                    0L
            );
        }
    }

    private void initRenderers() {
        worldScene.init();
        try {
            Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
            AuthenticCharacterInstance localVisual = worldScene.createCharacterInstance(
                    ffxiRoot,
                    clientState.getSelectedCharacterAppearance()
            );
            SceneActor localActor = new SceneActor(characterId, characterName, SceneActor.ActorType.PLAYER);
            localActor.setVisualModel(localVisual);
            worldScene.setLocalPlayer(localActor);
            log.info("Initialized authentic local player visual actor in WorldScene");
        } catch (Exception e) {
            log.error("Failed to load character model for local player", e);
        }
        loadZone(currentZoneId <= 0 ? 230 : currentZoneId);
    }

    private void loadZone(int zoneId) {
        this.currentZoneId = zoneId;
        Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
        worldScene.loadZone(ffxiRoot, zoneId);
        this.zoneInteractions = worldScene.getZoneInteractions();
    }

    private byte[] loadZoneBytes(int zoneId) {
        return worldScene.loadZoneBytes(zoneId);
    }

    @Override
    public void onUpdate(float dt) {
        long handle = windowService.getHandle();
        long now = System.currentTimeMillis();

        GamepadSnapshot gamepad = (gamepadService != null)
                ? gamepadService.getSnapshot()
                : GamepadSnapshot.DISCONNECTED;
        if (gamepadService != null) {
            for (String event : gamepadService.drainHotPlugEvents()) {
                debugLog.log(event);
            }
        }

        // Update transition fader & HUD alert fade timers BEFORE polling camera/movement input
        screenFader.update(dt);
        hudOverlay.updateAlerts(dt);

        boolean windowFocused = isWindowFocused(handle);
        boolean uiWantsKeyboard = isImGuiCapturingKeyboard(handle);
        boolean uiWantsMouse = isImGuiCapturingMouse(handle);
        boolean inputLocked = screenFader.isInputLocked();
        boolean allowGameplayInput = !inputLocked && windowFocused && !uiWantsKeyboard;

        pollHotkeys(handle, dt, windowFocused, uiWantsKeyboard, inputLocked, gamepad);

        if (allowGameplayInput) {
            camera.update(handle, dt);
            if (camera instanceof SceneCamera sceneCam) {
                sceneCam.applyGamepadInput(gamepad, dt);
            }
        }

        float moveSpeed = 0.0f;
        int moveFlags = MovementFlags.IDLE;

        if (inputLocked) {
            clientState.updatePosition(
                    movementHandler.getSimX(), movementHandler.getSimY(), movementHandler.getSimZ(),
                    clientState.getYaw(), clientState.getPitch(),
                    clientState.getLastServerTick()
            );
        } else {
            if (!movementHandler.isInitialized()) {
                movementHandler.resetForZoneTransition(
                        clientState.getX(), clientState.getY(), clientState.getZ(),
                        clientState.getYaw(), clientState.getPitch()
                );
            }

            float combinedForward = 0.0f;
            float combinedStrafe = 0.0f;
            boolean combinedJump = false;
            boolean combinedStrafing = false;

            if (allowGameplayInput) {
                if (handle != 0L) {
                    if (GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS) combinedForward += 1.0f;
                    if (GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS) combinedForward -= 1.0f;
                    if (GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS) combinedStrafe += 1.0f;
                    if (GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS) combinedStrafe -= 1.0f;
                    combinedJump = GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
                    combinedStrafing = !uiWantsMouse
                            && GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
                }

                if (gamepad.connected()) {
                    combinedForward += gamepad.moveY();
                    combinedStrafe += gamepad.moveX();
                    if (gamepad.strafeRight()) combinedStrafe += 1.0f;
                    if (gamepad.strafeLeft()) combinedStrafe -= 1.0f;
                    combinedJump |= gamepad.jumpPressed();
                    combinedStrafing |= gamepad.leftTrigger() > 0.5f;
                }
            }

            ZoneCollisionSystem collisionSystem = (worldScene.getLoadedZone() != null)
                    ? worldScene.getLoadedZone().collisionSystem()
                    : null;
            float cameraYaw = (camera != null) ? camera.getYaw() : clientState.getYaw();

            var moveResult = movementHandler.compute(
                    combinedForward,
                    combinedStrafe,
                    combinedJump,
                    combinedStrafing && camera != null,
                    cameraYaw,
                    dt,
                    now,
                    collisionSystem
            );

            clientState.updatePosition(
                    moveResult.x(), moveResult.y(), moveResult.z(),
                    moveResult.yaw(), moveResult.pitch(),
                    clientState.getLastServerTick()
            );
            camera.setTarget(moveResult.x(), moveResult.y(), moveResult.z());

            moveSpeed = (float) Math.hypot(moveResult.vx(), moveResult.vz());
            moveFlags = moveResult.moveFlags();

            if (moveResult.shouldSendPacket() && !localPreviewActive) {
                networkAdapter.sendMovement(
                        moveResult.simX(), moveResult.simY(), moveResult.simZ(),
                        moveResult.vx(), moveResult.vy(), moveResult.vz(),
                        moveResult.yaw(), moveResult.pitch(),
                        moveResult.moveFlags(),
                        movementHandler.getClientTickCounter()
                );
            }
        }

        // Sync Scene Actors via RemoteActorSynchronizer + shared CharacterAssetCache
        Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
        RemoteActorSynchronizer.syncActors(worldScene, clientState, ffxiRoot, moveSpeed, moveFlags, now);

        // Check Zoneline Intersections
        activeZoneline = null;
        for (ZoneInteraction zi : zoneInteractions) {
            if (zi.isZoneLine() && zi.containsHorizontal(clientState.getX(), clientState.getZ(), 3.0f)) {
                activeZoneline = zi;
                break;
            }
        }

        // Render 3D OpenGL Viewport & HUD overlays
        if (handle != 0L) {
            render3dViewportAndOverlays(handle, dt, now, ffxiRoot);
        }

        panel.updateKeepAlive(keepAlive.getStatus(), keepAlive.getLastRttMs());
        panel.updateGamepadStatus(gamepad, gamepadService != null ? gamepadService.getLastConnectionEvent() : "");
        panel.setEquipmentDebugOpen(equipmentDebugPanel != null && equipmentDebugPanel.isVisible());
        panel.render();
        radarPanel.render();
        debugLog.render();

        processPanelIntents();

        if (clientState.getConnectionState() == ClientConnectionState.DISCONNECTED) {
            stateService.changeState(unauthProvider::get);
        }
    }

    private void pollHotkeys(
            long handle,
            float dt,
            boolean windowFocused,
            boolean uiWantsKeyboard,
            boolean inputLocked,
            GamepadSnapshot gamepad
    ) {
        boolean allowKeys = handle != 0L && windowFocused && !uiWantsKeyboard;

        boolean f1Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F1) == GLFW.GLFW_PRESS;
        if (f1Down && !f1Pressed) {
            wireframe = !wireframe;
        }
        f1Pressed = f1Down;

        boolean f2Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F2) == GLFW.GLFW_PRESS;
        if (f2Down && !f2Pressed) {
            showVisualZone = !showVisualZone;
        }
        f2Pressed = f2Down;

        boolean f3Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F3) == GLFW.GLFW_PRESS;
        if (f3Down && !f3Pressed) {
            showCharacterModels = !showCharacterModels;
        }
        f3Pressed = f3Down;

        boolean f4Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F4) == GLFW.GLFW_PRESS;
        if (f4Down && !f4Pressed) {
            showCollisionCylinders = !showCollisionCylinders;
        }
        f4Pressed = f4Down;

        boolean f5Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F5) == GLFW.GLFW_PRESS;
        if (f5Down && !f5Pressed && equipmentDebugPanel != null) {
            equipmentDebugPanel.toggle();
        }
        f5Pressed = f5Down;

        boolean f11Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F11) == GLFW.GLFW_PRESS;
        if (f11Down && !f11Pressed) {
            pendingScreenshotCapture = true;
        }
        f11Pressed = f11Down;

        boolean f12Down = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_F12) == GLFW.GLFW_PRESS;
        if (f12Down && !f12Pressed) {
            pendingRenderDocCapture = true;
        }
        f12Pressed = f12Down;

        float zoomRate = 50.0f;
        if (allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_PAGE_UP) == GLFW.GLFW_PRESS) {
            radarPanel.getConfig().zoomSmooth(-zoomRate * dt);
        }
        if (allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_PAGE_DOWN) == GLFW.GLFW_PRESS) {
            radarPanel.getConfig().zoomSmooth(zoomRate * dt);
        }

        boolean mDown = allowKeys && GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_M) == GLFW.GLFW_PRESS;
        if (mDown && !mKeyPressed && inGameMapPanel != null) {
            inGameMapPanel.toggle();
        }
        mKeyPressed = mDown;

        if (!inputLocked && windowFocused && !uiWantsKeyboard && gamepad != null && gamepad.connected()) {
            if (gamepad.toggleMapJustPressed() && inGameMapPanel != null) {
                inGameMapPanel.toggle();
            }
            if (gamepad.toggleEquipDebugJustPressed() && equipmentDebugPanel != null) {
                equipmentDebugPanel.toggle();
            }
        }
    }

    private static boolean isWindowFocused(long handle) {
        return handle != 0L && GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE;
    }

    private static boolean isImGuiCapturingKeyboard(long handle) {
        if (handle == 0L) {
            return false;
        }
        try {
            var imguiCtx = ImGui.getCurrentContext();
            if (imguiCtx != null && imguiCtx.isValidPtr()) {
                return ImGui.getIO().getWantCaptureKeyboard();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isImGuiCapturingMouse(long handle) {
        if (handle == 0L) {
            return false;
        }
        try {
            var imguiCtx = ImGui.getCurrentContext();
            if (imguiCtx != null && imguiCtx.isValidPtr()) {
                return ImGui.getIO().getWantCaptureMouse();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void render3dViewportAndOverlays(long handle, float dt, long now, Path ffxiRoot) {
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(handle, width, height);
        int fbWidth = Math.max(1, width[0]);
        int fbHeight = Math.max(1, height[0]);

        VanadielTime vTime = prepareSceneForRender();

        if (pendingRenderDocCapture) {
            pendingRenderDocCapture = false;
            triggerRenderDocCapture();
        }

        worldScene.update(dt, vTime);
        worldScene.render(fbWidth, fbHeight);

        renderHudNameplatesToViewport(fbWidth, fbHeight, now);

        if (pendingScreenshotCapture) {
            pendingScreenshotCapture = false;
            captureViewportScreenshot();
        }

        screenFader.render(handle, fbWidth, fbHeight);

        hudOverlay.renderClockBanner(vTime, activeZoneline);
        hudOverlay.renderAlertBanner(fbWidth, fbHeight);

        if (inGameMapPanel != null) {
            inGameMapPanel.render(
                    currentZoneId,
                    clientState.getX(), clientState.getY(), clientState.getZ(), clientState.getYaw(),
                    zoneInteractions,
                    clientState.getRemoteEntities().values()
            );
        }

        if (equipmentDebugPanel != null) {
            SceneActor localActor = worldScene.getLocalPlayerActor();
            AuthenticCharacterInstance currentVisual = localActor != null ? localActor.getVisualModel() : null;
            equipmentDebugPanel.render(
                    ffxiRoot,
                    worldScene.getCharacterAssetCache(),
                    clientState.getSelectedCharacterAppearance(),
                    currentVisual,
                    worldScene::replaceLocalPlayerVisual,
                    worldScene::unloadLocalPlayerVisual
            );
        }
    }

    private VanadielTime prepareSceneForRender() {
        VanadielTime vTime = hudOverlay.resolveCurrentTime();

        worldScene.setWeatherPreset(WeatherPreset.getById(hudOverlay.getCurrentWeather().getDatCode()));
        worldScene.setManualTimeOverride(hudOverlay.isManualTimeOverride());
        worldScene.setManualTimeHour(hudOverlay.getManualTimeHour());
        worldScene.setShowVisualZone(showVisualZone);
        worldScene.setShowCharacterModels(showCharacterModels);
        worldScene.setShowCollisionMesh(wireframe);
        worldScene.setShowCollisionMarkers(showCollisionCylinders);
        worldScene.setRenderZoneLines(panel.isShowZoneLines());

        if (worldScene.getCamera() != camera) {
            worldScene.getCamera().setTarget(camera.getTargetX(), camera.getTargetY(), camera.getTargetZ());
            worldScene.getCamera().setYaw(camera.getYaw());
            worldScene.getCamera().setPitch(camera.getPitch());
            worldScene.getCamera().setDistance(camera.getDistance());
        }
        return vTime;
    }

    private void renderHudNameplatesToViewport(int fbWidth, int fbHeight, long now) {
        float aspect = (float) fbWidth / (float) fbHeight;
        float[] proj = new float[16];
        float[] view = new float[16];
        worldScene.getCamera().getProjectionMatrix(aspect).get(proj);
        worldScene.getCamera().getViewMatrix().get(view);
        hudOverlay.renderNameplates(
                clientState,
                characterName,
                proj,
                view,
                fbWidth,
                fbHeight,
                now,
                worldScene,
                worldScene.getFontMojiGlRenderer(),
                activeZoneline
        );
    }

    private void processPanelIntents() {
        if (panel.isPingRequested()) {
            debugLog.log("PING sent");
            keepAlive.sendPing();
        }
        if (panel.isMapToggleRequested() && inGameMapPanel != null) {
            inGameMapPanel.toggle();
        }
        if (panel.isEquipmentDebugToggleRequested() && equipmentDebugPanel != null) {
            equipmentDebugPanel.toggle();
        }
        if (panel.isLogoutRequested()) {
            doLogout();
        }
        if (panel.isCharacterSelectRequested()) {
            doCharacterSelect();
        }
        if (panel.getWorldWarpRequestedZoneId() >= 0) {
            int warpZoneId = panel.getWorldWarpRequestedZoneId();
            debugLog.log("Zone-Aware Warp requested -> " + ZoneNameRegistry.getZoneName(warpZoneId) + " (#" + warpZoneId + ")");
            networkAdapter.sendWorldWarpRequest(warpZoneId);
        }
        if (panel.getLocalPreviewWarpZoneId() >= 0) {
            int previewZoneId = panel.getLocalPreviewWarpZoneId();
            startLocalPreviewWarp(previewZoneId);
        }
        if (debugLog.isScreenshotRequested()) {
            pendingScreenshotCapture = true;
        }
        if (debugLog.isRenderDocCaptureRequested()) {
            pendingRenderDocCapture = true;
        }
        panel.clearIntents();
        debugLog.clearIntents();

        if (windowService.getHandle() == 0L) {
            if (pendingRenderDocCapture) {
                pendingRenderDocCapture = false;
                triggerRenderDocCapture();
            }
            if (pendingScreenshotCapture) {
                pendingScreenshotCapture = false;
                debugLog.log("Screenshot skipped (headless / no OpenGL viewport)");
            }
        }
    }

    private void startLocalPreviewWarp(int previewZoneId) {
        debugLog.log("Local Preview (Debug) warp -> " + ZoneNameRegistry.getZoneName(previewZoneId) + " (#" + previewZoneId + ")");
        float spawnX = 0f;
        float spawnY = 0f;
        float spawnZ = 0f;
        byte[] targetBytes = loadZoneBytes(previewZoneId);
        if (targetBytes != null && targetBytes.length > 0) {
            List<ZoneInteraction> targetInteractions = ZoneInteractionParser.parseInteractions(targetBytes);
            for (ZoneInteraction zi : targetInteractions) {
                if (zi.isZoneEntrance()) {
                    spawnX = zi.getPosition().x();
                    spawnY = zi.getPosition().y();
                    spawnZ = zi.getPosition().z();
                    break;
                }
            }
        }

        final float fx = spawnX;
        final float fy = spawnY;
        final float fz = spawnZ;
        Runnable localSwap = () -> {
            this.localPreviewActive = true;
            this.currentZoneId = previewZoneId;
            loadZone(previewZoneId);
            movementHandler.resetForZoneTransition(fx, fy, fz, 0.0f, 0.0f);
            clientState.updatePosition(fx, fy, fz, 0.0f, 0.0f, clientState.getLastServerTick());
            clientState.clearRemoteEntities();
            camera.setTarget(fx, fy, fz);
            camera.setYaw(0.0f);
            camera.setPitch(SceneCamera.DEFAULT_PITCH);
            activeZoneline = null;
            hudOverlay.showAlert("Local Preview: " + ZoneNameRegistry.getZoneName(previewZoneId) + " (debug only)", false);
            debugLog.log(String.format("Local preview loaded Zone #%d at (%.1f, %.1f, %.1f)", previewZoneId, fx, fy, fz));
        };

        if (windowService.getHandle() != 0L) {
            screenFader.startTransition(0.35f, localSwap);
        } else {
            localSwap.run();
        }
    }

    private void captureViewportScreenshot() {
        try {
            Path saved = ScreenshotCapture.captureActiveFramebuffer(
                    "ingame_zone" + currentZoneId + "_" + System.currentTimeMillis()
            );
            debugLog.log("Screenshot saved -> " + saved.toAbsolutePath());
        } catch (Exception e) {
            log.warn("Failed to capture viewport screenshot: {}", e.getMessage(), e);
            debugLog.log("Screenshot capture failed: " + e.getMessage());
        }
    }

    private void triggerRenderDocCapture() {
        if (RenderDocCapture.triggerCapture()) {
            debugLog.log("RenderDoc frame capture triggered -> " + RenderDocCapture.getRenderDocDirectory().toAbsolutePath());
        } else {
            debugLog.log("RenderDoc not attached (launch under RenderDoc to capture .rdc)");
        }
    }

    @Override
    public void onExit() {
        active = false;
        localPreviewActive = false;
        pendingScreenshotCapture = false;
        pendingRenderDocCapture = false;
        networkAdapter.setAlertListener(null);
        networkAdapter.cancelZoneTransition();
        keepAlive.stop();
        movementHandler.reset();
        clientState.resetZoneSession();

        if (equipmentDebugPanel != null) {
            try { equipmentDebugPanel.dispose(); } catch (Exception ignored) {}
        }
        worldScene.close();
        if (inGameMapPanel != null) {
            try { inGameMapPanel.close(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onHandlePacket(Object packet) {
        if (packet instanceof PongMessage pong) {
            handlePongPacket(pong);
        } else if (packet instanceof PlayerMovementResponse moveResp) {
            handleMovementResponse(moveResp);
        } else if (packet instanceof ZoneTransferNotification transfer) {
            handleZoneTransfer(transfer);
        }
    }

    public void handleZoneTransfer(ZoneTransferNotification transfer) {
        String targetName = ZoneNameRegistry.getZoneName(transfer.targetZoneId());
        debugLog.log("Zone transition incoming -> " + targetName + " (Zone #" + transfer.targetZoneId() + ")");
        networkAdapter.beginZoneTransition(transfer.targetZoneId());

        long handle = windowService.getHandle();
        Runnable swapAction = () -> {
            this.localPreviewActive = false;
            this.currentZoneId = transfer.targetZoneId();
            try {
                loadZone(transfer.targetZoneId());
            } catch (RuntimeException e) {
                networkAdapter.cancelZoneTransition();
                throw e;
            }

            // Commit deferred ClientState update & lift stale-packet guard BEFORE sending initial IDLE packet
            networkAdapter.commitZoneTransfer(transfer);

            movementHandler.resetForZoneTransition(
                    transfer.spawnX(), transfer.spawnY(), transfer.spawnZ(),
                    transfer.spawnYaw(), transfer.spawnPitch()
            );
            camera.setTarget(transfer.spawnX(), transfer.spawnY(), transfer.spawnZ());
            camera.setYaw(transfer.spawnYaw());
            camera.setPitch(transfer.spawnPitch() != 0.0f ? transfer.spawnPitch() : SceneCamera.DEFAULT_PITCH);
            activeZoneline = null;

            // Immediately send an initial IDLE PlayerMovementRequest so Gateway opens the new zone stream
            // and NPCs/peers spawn right away.
            networkAdapter.sendMovement(
                    transfer.spawnX(), transfer.spawnY(), transfer.spawnZ(),
                    0.0f, 0.0f, 0.0f,
                    transfer.spawnYaw(), transfer.spawnPitch(),
                    MovementFlags.IDLE,
                    movementHandler.getClientTickCounter()
            );

            debugLog.log(String.format("Arrived in %s (#%d) at (%.1f, %.1f, %.1f) yaw=%.1f",
                    targetName, transfer.targetZoneId(),
                    transfer.spawnX(), transfer.spawnY(), transfer.spawnZ(),
                    transfer.spawnYaw()));
        };

        if (handle != 0L) {
            float halfFadeSeconds = (transfer.fadeDurationMs() > 0)
                    ? Math.clamp(transfer.fadeDurationMs() / 2000.0f, 0.15f, 1.5f)
                    : 0.35f;
            screenFader.startTransition(halfFadeSeconds, swapAction);
        } else {
            swapAction.run();
        }
    }

    private void handlePongPacket(PongMessage pong) {
        keepAlive.handlePong(pong);
        debugLog.log(String.format("PONG received (RTT: %dms)", keepAlive.getLastRttMs()));
    }

    private void handleMovementResponse(PlayerMovementResponse moveResp) {
        if (localPreviewActive) {
            return;
        }
        float preSimX = movementHandler.getSimX();
        float preSimY = movementHandler.getSimY();
        float preSimZ = movementHandler.getSimZ();
        float dx = preSimX - moveResp.x();
        float dz = preSimZ - moveResp.z();
        float dist = (float) Math.hypot(dx, dz);

        movementHandler.reconcile(moveResp.x(), moveResp.y(), moveResp.z(), moveResp.reconciled());
        clientState.setLastServerTick(moveResp.serverTick());

        if (moveResp.reconciled() || dist > 2.0f) {
            log.warn("Authoritative position reconciliation (dist={}): server=({}, {}, {}), sim=({}, {}, {})",
                    dist, moveResp.x(), moveResp.y(), moveResp.z(),
                    preSimX, preSimY, preSimZ);
            debugLog.log(String.format("Position reconciled with server (delta=%.2fm)", dist));
        }
    }

    private void doLogout() {
        keepAlive.stop();
        movementHandler.reset();
        clientState.reset();
        debugLog.log("Signing out...");
        networkAdapter.sendLogout();
        stateService.changeState(unauthProvider::get);
    }

    private void doCharacterSelect() {
        keepAlive.stop();
        movementHandler.reset();
        clientState.resetZoneSession();
        clientState.setSelectedCharacterId(null);
        clientState.setConnectionState(ClientConnectionState.IN_LOBBY);
        debugLog.log("Returning to Character Selection...");
        AuthenticatedState next = authProvider.get();
        next.init(accountId);
        stateService.changeState(() -> next);
    }
}

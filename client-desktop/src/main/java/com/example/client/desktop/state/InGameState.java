package com.example.client.desktop.state;

import com.example.asset.config.FfxiPathConfig;
import com.example.asset.interaction.ZoneInteraction;
import com.example.asset.interaction.ZoneInteractionParser;
import com.example.asset.geometry.Vector3f;
import com.example.client.desktop.camera.Camera;
import com.ffxi.viewer.StrafeDirection;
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
import com.example.client.desktop.ui.RenderDebugPanel;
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
    private final RenderDebugPanel renderDebugPanel = new RenderDebugPanel();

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

    private final InGameHotkeyState hotkeys = new InGameHotkeyState();
    private List<ZoneInteraction> zoneInteractions = List.of();
    private ZoneInteraction activeZoneline = null;
    private PlayerMovementResponse pendingMovementResponse = null;
    private long lastReconciledServerTick = -1L;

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
        pendingMovementResponse = null;
        lastReconciledServerTick = -1L;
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

    @Override
    public void onUpdate(float dt) {
        long handle = windowService.getHandle();
        long now = System.currentTimeMillis();
        renderDebugPanel.recordFrame(dt);

        GamepadSnapshot gamepad = (gamepadService != null)
                ? gamepadService.getSnapshot()
                : GamepadSnapshot.DISCONNECTED;
        InGameDebugActions.drainGamepadHotPlugEvents(gamepadService, debugLog);

        // Update transition fader & HUD alert fade timers BEFORE polling camera/movement input
        screenFader.update(dt);
        hudOverlay.updateAlerts(dt);

        boolean windowFocused = InGameDebugActions.isWindowFocused(handle);
        boolean uiWantsKeyboard = InGameDebugActions.isImGuiCapturingKeyboard(handle);
        boolean uiWantsMouse = InGameDebugActions.isImGuiCapturingMouse(handle);
        boolean inputLocked = screenFader.isInputLocked();
        boolean allowGameplayInput = !inputLocked && windowFocused && !uiWantsKeyboard;

        hotkeys.poll(
                handle, dt, windowFocused, uiWantsKeyboard, inputLocked,
                gamepad, radarPanel, inGameMapPanel, equipmentDebugPanel, renderDebugPanel
        );
        if (hotkeys.pollFirstPersonToggle(handle, handle != 0L && allowGameplayInput)
                && camera instanceof SceneCamera sceneCam) {
            sceneCam.toggleFirstPerson();
        }
        if (allowGameplayInput) {
            camera.update(handle, dt);
            if (camera instanceof SceneCamera sceneCam) {
                sceneCam.applyGamepadInput(gamepad, dt);
            }
        }
        if (pendingMovementResponse != null) {
            PlayerMovementResponse latest = pendingMovementResponse;
            pendingMovementResponse = null;
            lastReconciledServerTick = latest.serverTick();
            InGameMovementBridge.applyMovementResponse(latest, movementHandler, clientState, worldScene, debugLog);
        }

        MovementStepSummary step = stepPlayerMovement(
                handle, dt, now, inputLocked, allowGameplayInput, uiWantsMouse, gamepad
        );

        // Sync Scene Actors via RemoteActorSynchronizer + shared CharacterAssetCache
        Path ffxiRoot = FfxiPathConfig.resolveFfxiInstallDirectory();
        RemoteActorSynchronizer.syncActors(
                worldScene, clientState, ffxiRoot,
                step.moveSpeed(), step.moveFlags(),
                step.strafeDirection(), step.jumpTriggered(),
                step.groundNormal(), step.grounded(), now
        );

        activeZoneline = InGameDebugActions.detectActiveZoneline(zoneInteractions, clientState.getX(), clientState.getZ());

        // Render 3D OpenGL Viewport & HUD overlays
        if (handle != 0L) {
            render3dViewportAndOverlays(handle, dt, now, ffxiRoot);
        }

        renderImGuiPanels(gamepad);
        processPanelIntents();
        if (clientState.getConnectionState() == ClientConnectionState.DISCONNECTED) {
            stateService.changeState(unauthProvider::get);
        }
    }

    private MovementStepSummary stepPlayerMovement(
            long handle,
            float dt,
            long now,
            boolean inputLocked,
            boolean allowGameplayInput,
            boolean uiWantsMouse,
            GamepadSnapshot gamepad
    ) {
        if (inputLocked) {
            clientState.updatePosition(
                    movementHandler.getSimX(), movementHandler.getSimY(), movementHandler.getSimZ(),
                    clientState.getYaw(), clientState.getPitch(),
                    clientState.getLastServerTick()
            );
            return new MovementStepSummary(
                    0.0f, MovementFlags.IDLE, StrafeDirection.NONE, false,
                    movementHandler.getBodyState().floorNormal(), movementHandler.isGrounded()
            );
        }

        if (!movementHandler.isInitialized()) {
            movementHandler.resetForZoneTransition(
                    clientState.getX(), clientState.getY(), clientState.getZ(),
                    clientState.getYaw(), clientState.getPitch()
            );
        }

        MovementInput input = GameplayInputSampler.sample(handle, allowGameplayInput, uiWantsMouse, gamepad);

        ZoneCollisionSystem collisionSystem = (worldScene.getLoadedZone() != null)
                ? worldScene.getLoadedZone().collisionSystem()
                : null;
        float cameraYaw = clientState.getYaw();
        var camCtx = InGameMovementBridge.captureCameraContext(camera, cameraYaw);

        var moveResult = movementHandler.compute(
                input,
                camCtx.firstPerson(),
                camCtx.lockedOn(),
                camCtx.lockTargetX(),
                camCtx.lockTargetZ(),
                camCtx.cameraYaw(),
                dt,
                now,
                collisionSystem
        );

        clientState.updatePosition(
                moveResult.x(), moveResult.y(), moveResult.z(),
                moveResult.yaw(), moveResult.pitch(),
                clientState.getLastServerTick()
        );
        InGameMovementBridge.syncCameraAfterStep(
                camera, handle, camCtx.firstPerson(), input.strafe(), moveResult
        );

        if (moveResult.shouldSendPacket() && !localPreviewActive) {
            networkAdapter.sendMovement(
                    moveResult.simX(), moveResult.simY(), moveResult.simZ(),
                    moveResult.vx(), moveResult.vy(), moveResult.vz(),
                    moveResult.yaw(), moveResult.pitch(),
                    moveResult.moveFlags(),
                    movementHandler.getClientTickCounter()
            );
        }

        float moveSpeed = (float) Math.hypot(moveResult.vx(), moveResult.vz());
        return new MovementStepSummary(
                moveSpeed, moveResult.moveFlags(),
                moveResult.strafeDirection(), moveResult.jumpTriggered(),
                movementHandler.getBodyState().floorNormal(), movementHandler.isGrounded()
        );
    }

    private void renderImGuiPanels(GamepadSnapshot gamepad) {
        panel.updateKeepAlive(keepAlive.getStatus(), keepAlive.getLastRttMs());
        panel.updateGamepadStatus(gamepad, gamepadService != null ? gamepadService.getLastConnectionEvent() : "");
        panel.setEquipmentDebugOpen(equipmentDebugPanel != null && equipmentDebugPanel.isVisible());
        panel.setRenderDebugOpen(renderDebugPanel.isVisible());
        panel.render();
        radarPanel.render();
        debugLog.render();
        renderDebugPanel.render(
                worldScene.getLastDrawnZoneChunkCount(),
                worldScene.getLastCulledZoneChunkCount(),
                worldScene.getActors().size(),
                windowService.isVsyncEnabled(),
                windowService::setVsyncEnabled
        );
    }

    private record MovementStepSummary(
            float moveSpeed,
            int moveFlags,
            StrafeDirection strafeDirection,
            boolean jumpTriggered,
            Vector3f groundNormal,
            boolean grounded
    ) {
    }

    private void render3dViewportAndOverlays(long handle, float dt, long now, Path ffxiRoot) {
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(handle, width, height);
        int fbWidth = Math.max(1, width[0]);
        int fbHeight = Math.max(1, height[0]);

        VanadielTime vTime = prepareSceneForRender();

        if (hotkeys.isPendingRenderDocCapture()) {
            hotkeys.setPendingRenderDocCapture(false);
            InGameDebugActions.triggerRenderDocCapture(debugLog);
        }

        long updateStartNs = System.nanoTime();
        worldScene.update(dt, vTime);
        long renderStartNs = System.nanoTime();
        worldScene.render(fbWidth, fbHeight);
        long renderEndNs = System.nanoTime();
        renderDebugPanel.recordRenderStages(
                (renderStartNs - updateStartNs) * 1.0e-6f,
                (renderEndNs - renderStartNs) * 1.0e-6f
        );

        renderHudNameplatesToViewport(fbWidth, fbHeight, now);

        if (hotkeys.isPendingScreenshotCapture()) {
            hotkeys.setPendingScreenshotCapture(false);
            InGameDebugActions.captureViewportScreenshot(currentZoneId, debugLog);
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
        worldScene.setShowVisualZone(hotkeys.isShowVisualZone());
        worldScene.setShowCharacterModels(hotkeys.isShowCharacterModels());
        worldScene.setShowCollisionMesh(hotkeys.isWireframe());
        worldScene.setShowCollisionMarkers(hotkeys.isShowCollisionCylinders());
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
        if (panel.isRenderDebugToggleRequested()) {
            renderDebugPanel.toggle();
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
            hotkeys.setPendingScreenshotCapture(true);
        }
        if (debugLog.isRenderDocCaptureRequested()) {
            hotkeys.setPendingRenderDocCapture(true);
        }
        panel.clearIntents();
        debugLog.clearIntents();
        hotkeys.flushHeadlessCaptures(windowService.getHandle(), debugLog);
    }

    private void startLocalPreviewWarp(int previewZoneId) {
        debugLog.log("Local Preview (Debug) warp -> " + ZoneNameRegistry.getZoneName(previewZoneId) + " (#" + previewZoneId + ")");
        float[] spawn = InGameDebugActions.resolvePreviewSpawn(worldScene.loadZoneBytes(previewZoneId));
        final float fx = spawn[0];
        final float fy = spawn[1];
        final float fz = spawn[2];
        Runnable localSwap = () -> {
            this.localPreviewActive = true;
            this.pendingMovementResponse = null;
            this.lastReconciledServerTick = -1L;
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

    @Override
    public void onExit() {
        active = false;
        localPreviewActive = false;
        pendingMovementResponse = null;
        lastReconciledServerTick = -1L;
        hotkeys.reset();
        renderDebugPanel.reset();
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
            keepAlive.handlePong(pong);
            debugLog.log(String.format("PONG received (RTT: %dms)", keepAlive.getLastRttMs()));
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
            this.pendingMovementResponse = null;
            this.lastReconciledServerTick = -1L;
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

    private void handleMovementResponse(PlayerMovementResponse moveResp) {
        if (localPreviewActive || moveResp.serverTick() < lastReconciledServerTick) {
            return;
        }
        if (pendingMovementResponse == null
                || moveResp.serverTick() >= pendingMovementResponse.serverTick()) {
            pendingMovementResponse = moveResp;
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

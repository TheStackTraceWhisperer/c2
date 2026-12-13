package com.example.client.desktop.state;

import com.example.client.desktop.camera.Camera;
import com.example.client.desktop.input.MovementInputHandler;
import com.example.client.desktop.scene.SceneCamera;
import com.example.client.desktop.scene.WorldScene;
import com.example.client.desktop.ui.DebugLogPanel;
import com.example.client.state.ClientState;
import com.example.zone.dto.PlayerMovementResponse;
import com.ffxi.viewer.collision.ZoneCollisionSystem;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private glue between {@link SceneCamera} state, {@link MovementInputHandler},
 * and authoritative server reconciliation.
 */
@Slf4j
final class InGameMovementBridge {

    private InGameMovementBridge() {
    }

    record CameraMovementContext(
            boolean firstPerson,
            boolean lockedOn,
            float lockTargetX,
            float lockTargetZ,
            float cameraYaw
    ) {
    }

    static CameraMovementContext captureCameraContext(Camera camera, float fallbackYaw) {
        if (camera == null) {
            return new CameraMovementContext(false, false, 0.0f, 0.0f, fallbackYaw);
        }
        float cameraYaw = camera.getYaw();
        if (!(camera instanceof SceneCamera sceneCam)) {
            return new CameraMovementContext(false, false, 0.0f, 0.0f, cameraYaw);
        }
        boolean lockedOn = sceneCam.isLockedOn();
        float lockX = lockedOn ? sceneCam.getRigState().getLockTargetX() : 0.0f;
        float lockZ = lockedOn ? sceneCam.getRigState().getLockTargetZ() : 0.0f;
        return new CameraMovementContext(sceneCam.isFirstPerson(), lockedOn, lockX, lockZ, cameraYaw);
    }

    static void syncCameraAfterStep(
            Camera camera,
            long handle,
            boolean firstPerson,
            float strafeInput,
            MovementInputHandler.MovementResult moveResult
    ) {
        if (camera == null) {
            return;
        }
        if (firstPerson && Math.abs(strafeInput) > 1e-4f) {
            camera.setYaw(moveResult.yaw());
        }
        if (handle == 0L || !(camera instanceof SceneCamera)) {
            camera.setTarget(moveResult.x(), moveResult.y(), moveResult.z());
        }
    }

    static void applyMovementResponse(
            PlayerMovementResponse moveResp,
            MovementInputHandler movementHandler,
            ClientState clientState,
            WorldScene worldScene,
            DebugLogPanel debugLog
    ) {
        float preSimX = movementHandler.getSimX();
        float preSimY = movementHandler.getSimY();
        float preSimZ = movementHandler.getSimZ();
        float dx = preSimX - moveResp.x();
        float dz = preSimZ - moveResp.z();
        float dist = (float) Math.hypot(dx, dz);

        ZoneCollisionSystem collisionSystem = (worldScene.getLoadedZone() != null)
                ? worldScene.getLoadedZone().collisionSystem()
                : null;
        movementHandler.reconcile(
                moveResp.x(), moveResp.y(), moveResp.z(),
                moveResp.reconciled(), moveResp.clientTick(), collisionSystem
        );
        clientState.setLastServerTick(moveResp.serverTick());

        if (moveResp.reconciled() || dist > 2.0f) {
            log.warn("Authoritative position reconciliation (dist={}): server=({}, {}, {}), sim=({}, {}, {})",
                    dist, moveResp.x(), moveResp.y(), moveResp.z(),
                    preSimX, preSimY, preSimZ);
            debugLog.log(String.format("Position reconciled with server (delta=%.2fm)", dist));
        }
    }
}

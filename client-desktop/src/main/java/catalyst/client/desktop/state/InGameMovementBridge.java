package catalyst.client.desktop.state;

import catalyst.client.engine.camera.SceneCamera;
import catalyst.client.sdk.prediction.MovementController;
import catalyst.client.engine.scene.WorldScene;
import catalyst.client.desktop.ui.DebugLogPanel;
import catalyst.client.sdk.state.ClientState;
import catalyst.protocol.zone.PlayerMovementResponse;
import catalyst.sim.ZoneCollisionSystem;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private glue between {@link SceneCamera} state, {@link MovementController},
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

    static CameraMovementContext captureCameraContext(SceneCamera camera, float fallbackYaw) {
        if (camera == null) {
            return new CameraMovementContext(false, false, 0.0f, 0.0f, fallbackYaw);
        }
        float cameraYaw = camera.getYaw();
        boolean lockedOn = camera.isLockedOn();
        float lockX = lockedOn ? camera.getRigState().getLockTargetX() : 0.0f;
        float lockZ = lockedOn ? camera.getRigState().getLockTargetZ() : 0.0f;
        return new CameraMovementContext(camera.isFirstPerson(), lockedOn, lockX, lockZ, cameraYaw);
    }

    static void syncCameraAfterStep(
            SceneCamera camera,
            long handle,
            boolean firstPerson,
            float strafeInput,
            MovementController.MovementResult moveResult
    ) {
        if (camera == null) {
            return;
        }
        if (firstPerson && Math.abs(strafeInput) > 1e-4f) {
            camera.setYaw(moveResult.yaw());
        }
        if (handle == 0L) {
            camera.setTarget(moveResult.x(), moveResult.y(), moveResult.z());
        }
    }

    static void applyMovementResponse(
            PlayerMovementResponse moveResp,
            MovementController movementHandler,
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

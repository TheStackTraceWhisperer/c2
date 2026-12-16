package catalyst.client.desktop.state;

import catalyst.sim.geometry.Vector3f;
import catalyst.client.engine.scene.SceneActor;
import catalyst.client.engine.scene.WorldScene;
import catalyst.client.sdk.interp.InterpolatedEntityState;
import catalyst.client.sdk.state.ClientState;
import catalyst.client.sdk.state.ClientState.RemoteEntityState;
import catalyst.domain.character.JobId;
import catalyst.domain.character.MovementFlags;
import catalyst.domain.character.ActorAppearance;
import catalyst.domain.character.ActorLookType;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.sim.movement.StrafeDirection;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Synchronizes local and remote AOI entities from {@link ClientState} into {@link WorldScene} actors.
 */
@Slf4j
public final class RemoteActorSynchronizer {

    private RemoteActorSynchronizer() {
    }

    public static void syncActors(
            WorldScene worldScene,
            ClientState clientState,
            Path ffxiRoot,
            float localMoveSpeed,
            int localMoveFlags,
            long nowMillis
    ) {
        syncActors(
                worldScene, clientState, ffxiRoot,
                localMoveSpeed, localMoveFlags, StrafeDirection.NONE, false,
                Vector3f.UP, true, nowMillis
        );
    }

    public static void syncActors(
            WorldScene worldScene,
            ClientState clientState,
            Path ffxiRoot,
            float localMoveSpeed,
            int localMoveFlags,
            StrafeDirection localStrafeDirection,
            boolean localJumpTriggered,
            Vector3f localGroundNormal,
            boolean localGrounded,
            long nowMillis
    ) {
        syncLocalActor(
                worldScene.getLocalPlayerActor(), clientState,
                localMoveSpeed, localMoveFlags, localStrafeDirection,
                localJumpTriggered, localGroundNormal, localGrounded
        );
        boolean sceneInitialized = worldScene.isInitialized();
        for (var entity : clientState.getRemoteEntities().values()) {
            syncRemoteEntity(worldScene, clientState, ffxiRoot, entity, sceneInitialized, nowMillis);
        }
        pruneDespawnedActors(worldScene, clientState);
    }

    private static void syncLocalActor(
            SceneActor localActor,
            ClientState clientState,
            float localMoveSpeed,
            int localMoveFlags,
            StrafeDirection localStrafeDirection,
            boolean localJumpTriggered,
            Vector3f localGroundNormal,
            boolean localGrounded
    ) {
        if (localActor == null) {
            return;
        }
        localActor.setSimTransform(clientState.getX(), clientState.getY(), clientState.getZ(), clientState.getYaw());
        localActor.setMovementSpeed(localMoveSpeed);
        localActor.setMovementFlags(localMoveFlags);
        localActor.setStrafeDirection(localStrafeDirection != null ? localStrafeDirection : StrafeDirection.NONE);
        localActor.setGroundState(localGroundNormal, localGrounded);
        if (localJumpTriggered) {
            localActor.triggerJumpAnimation();
        }
    }

    private static void syncRemoteEntity(
            WorldScene worldScene,
            ClientState clientState,
            Path ffxiRoot,
            RemoteEntityState entity,
            boolean sceneInitialized,
            long nowMillis
    ) {
        InterpolatedEntityState interp = clientState.sampleInterpolatedEntity(entity.characterId(), nowMillis);
        SceneActor actor = worldScene.getActor(entity.characterId());
        boolean isNew = (actor == null);
        if (isNew) {
            actor = createRemoteActor(worldScene, ffxiRoot, entity, sceneInitialized);
            actor.setPosition(interp.x(), interp.y(), interp.z());
            actor.setRotation(interp.yaw());
            worldScene.addActor(actor);
        }
        actor.setTargetTransform(interp.x(), interp.y(), interp.z(), interp.yaw(), interp.vx(), interp.vy(), interp.vz());
        float speed = interp.speedHorizontal();
        actor.setMovementSpeed(speed);
        int flags = interp.moveFlags() != 0
                ? interp.moveFlags()
                : (speed > 0.1f ? MovementFlags.FORWARD : MovementFlags.IDLE);
        actor.setMovementFlags(flags);
    }

    private static SceneActor createRemoteActor(
            WorldScene worldScene,
            Path ffxiRoot,
            RemoteEntityState entity,
            boolean sceneInitialized
    ) {
        SceneActor.ActorType aType = (entity.mainJobId() == JobId.NPC)
                ? SceneActor.ActorType.NPC
                : SceneActor.ActorType.PLAYER;
        SceneActor actor = new SceneActor(entity.characterId(), entity.name(), aType);
        if (sceneInitialized) {
            loadActorVisual(worldScene, ffxiRoot, entity, actor);
        }
        return actor;
    }

    private static void loadActorVisual(
            WorldScene worldScene,
            Path ffxiRoot,
            RemoteEntityState entity,
            SceneActor actor
    ) {
        ActorAppearance appearance = entity.appearance();
        if (appearance != null && appearance.lookType() != ActorLookType.NONE) {
            try {
                actor.setVisualModel(worldScene.createCharacterInstance(ffxiRoot, appearance));
                return;
            } catch (Exception e) {
                log.warn("Failed to load appearance {} for entity {} ({}); falling back to default race: {}",
                        appearance, entity.characterId(), entity.name(), e.getMessage());
            }
        }
        try {
            actor.setVisualModel(worldScene.createCharacterInstance(ffxiRoot, resolveRaceForEntity(entity.mainJobId())));
        } catch (Exception e) {
            log.debug("Unable to create character model for entity {}: {}", entity.characterId(), e.toString());
        }
    }

    private static void pruneDespawnedActors(WorldScene worldScene, ClientState clientState) {
        List<Long> despawnedIds = new ArrayList<>();
        for (SceneActor a : worldScene.getActors()) {
            if (!a.isLocalPlayer() && !clientState.getRemoteEntities().containsKey(a.getId())) {
                despawnedIds.add(a.getId());
            }
        }
        for (long id : despawnedIds) {
            worldScene.removeActor(id);
        }
    }

    public static RaceGenderConfig resolveRaceForEntity(short jobId) {
        if (jobId == JobId.NPC) return RaceGenderConfig.ElvaanM;
        if (jobId == JobId.THIEF) return RaceGenderConfig.Mithra;
        if (jobId == JobId.WHITE_MAGE) return RaceGenderConfig.TaruM;
        if (jobId == JobId.BLACK_MAGE) return RaceGenderConfig.TaruF;
        if (jobId == JobId.PALADIN) return RaceGenderConfig.ElvaanM;
        if (jobId == JobId.RED_MAGE) return RaceGenderConfig.HumeF;
        if (jobId == JobId.MONK) return RaceGenderConfig.Galka;
        return RaceGenderConfig.HumeM;
    }
}

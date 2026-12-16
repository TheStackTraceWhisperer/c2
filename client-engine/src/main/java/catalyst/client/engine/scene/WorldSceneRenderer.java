package catalyst.client.engine.scene;

import catalyst.client.engine.camera.CameraMode;
import catalyst.client.engine.camera.SceneCamera;
import catalyst.sim.ZoneCollisionSystem;
import catalyst.client.engine.shadow.ActorShadowRenderer;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Package-private multi-pass 3D rendering coordinator and camera rig update helper for {@link WorldScene}.
 */
final class WorldSceneRenderer {

    private final WorldSceneLighting lighting = new WorldSceneLighting();
    private final WorldSceneSkyEffectRenderer skyEffectRenderer = new WorldSceneSkyEffectRenderer();
    private final WorldSceneGeometryRenderer geometryRenderer = new WorldSceneGeometryRenderer(lighting);
    private final Matrix4f actorFrustumVp = new Matrix4f();
    private final FrustumIntersection actorFrustum = new FrustumIntersection();

    static void updateCameraRig(WorldScene scene, WorldSceneZoneLoader zoneLoader, float dt) {
        SceneCamera camera = scene.getCamera();
        CameraMode mode = camera.getMode();
        if (mode != CameraMode.THIRD_PERSON && mode != CameraMode.FIRST_PERSON && mode != CameraMode.LOCK_ON) {
            return;
        }
        ZoneCollisionSystem collisionSystem = (zoneLoader.getLoadedZone() != null)
                ? zoneLoader.getLoadedZone().collisionSystem()
                : null;
        SceneActor localPlayer = scene.getLocalPlayerActor();
        if (localPlayer != null) {
            camera.updateRig(
                    localPlayer.getX(), localPlayer.getY(), localPlayer.getZ(),
                    localPlayer.getYaw(), dt, collisionSystem
            );
        } else if (collisionSystem != null) {
            camera.applyCollisionClamp(collisionSystem);
        }
    }

    static boolean shouldRenderActor(SceneActor actor, SceneActor localPlayerActor, SceneCamera camera) {
        if (actor == null || !actor.isVisible()) {
            return false;
        }
        return actor != localPlayerActor || camera.getLocalPlayerAlpha() > 0.01f;
    }

    int[] renderToFramebuffer(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            int targetFbo,
            int viewportWidth,
            int viewportHeight
    ) {
        FrameRenderContext ctx = WorldSceneContextBuilder.build(scene, resources, zoneLoader, viewportWidth, viewportHeight);
        geometryRenderer.renderDirectionalShadowPass(resources, zoneLoader, ctx);
        geometryRenderer.renderSsaoPass(resources, zoneLoader, ctx);
        prepareMainFramebuffer(scene, targetFbo, ctx);
        renderSkyAndCelestialLayers(scene, resources, zoneLoader, ctx);
        int[] stats = geometryRenderer.renderZoneGeometryPasses(scene, resources, zoneLoader, ctx);
        renderActorsAndEffects(scene, resources, zoneLoader, targetFbo, ctx);
        return stats;
    }

    private void prepareMainFramebuffer(WorldScene scene, int targetFbo, FrameRenderContext ctx) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, targetFbo);
        GL11.glViewport(0, 0, ctx.viewportWidth(), ctx.viewportHeight());
        float bgR = scene.isShowSkyDome() ? ctx.zoneEnv().clearColor().x : scene.getClearR();
        float bgG = scene.isShowSkyDome() ? ctx.zoneEnv().clearColor().y : scene.getClearG();
        float bgB = scene.isShowSkyDome() ? ctx.zoneEnv().clearColor().z : scene.getClearB();
        GL11.glClearColor(bgR, bgG, bgB, 1.0f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
    }

    private void renderSkyAndCelestialLayers(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            FrameRenderContext ctx
    ) {
        if (!scene.isShowSkyDome()) {
            return;
        }
        if (resources.getSkyDome() != null && ctx.zoneEnv().hasDome()) {
            boolean skyNeedsUpdate = (scene.getCurrentZoneId() != resources.getLastSkyZoneId())
                    || !ctx.weatherTag().equals(resources.getLastSkyWeatherTag())
                    || (scene.getWeatherPreset() != resources.getLastSkyDomePreset())
                    || Float.isNaN(resources.getLastSkyUpdateMinute())
                    || Math.abs(ctx.wrappedMinute() - resources.getLastSkyUpdateMinute()) > 0.25f;
            if (skyNeedsUpdate) {
                resources.getSkyDome().updateFromEnvironment(ctx.zoneEnv());
                resources.markSkyUpdated(scene.getCurrentZoneId(), ctx.weatherTag(), scene.getWeatherPreset(), ctx.wrappedMinute());
            }
            resources.getSkyDome().render(ctx.projectionMatrix(), ctx.viewMatrix(), ctx.cameraWorldPos(), 1.0f);
        }
        skyEffectRenderer.renderWeatherSkyLayers(
                resources.getZoneShader(),
                zoneLoader.getZoneTextureLoader(),
                zoneLoader.getWeatherSkyRenderChunks(),
                lighting,
                scene.isEnableFog(),
                scene.getElapsedSeconds(),
                ctx
        );
    }

    private void renderActorsAndEffects(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader,
            int targetFbo,
            FrameRenderContext ctx
    ) {
        if (scene.isShowCharacterModels() && resources.getCharacterShader() != null) {
            actorFrustum.set(actorFrustumVp.set(ctx.projectionMatrix()).mul(ctx.viewMatrix()));
            SceneActor localActor = scene.getLocalPlayerActor();
            for (SceneActor actor : scene.getActors()) {
                if (!shouldRenderActor(actor, localActor, scene.getCamera())) {
                    continue;
                }
                if (actor != localActor
                        && !actorFrustum.testSphere(actor.getX(), actor.getY() - 1.0f, actor.getZ(), 3.0f)) {
                    continue;
                }
                lighting.configureActorLighting(
                        resources.getCharacterShader(), zoneLoader.getLoadedZone(),
                        scene.isEnableFog(), actor, ctx
                );
                actor.render(resources.getCharacterShader(), ctx.projectionMatrix(), ctx.viewMatrix());
            }
        }

        if (shouldRenderActorShadows(scene, resources, zoneLoader)) {
            resources.getActorShadowRenderer().renderShadows(
                    targetFbo, ctx.viewportWidth(), ctx.viewportHeight(),
                    ctx.projectionMatrix(), ctx.viewMatrix(), ctx.cameraWorldPos(),
                    scene.getActors(), resources.getCharacterShader(),
                    zoneLoader.getLoadedZone().collisionSystem().collisionMap(),
                    ctx.pointLights(), ctx.pointLightIntensities(),
                    ctx.zoneEnv(), scene.getActorShadowMode()
            );
        }

        renderOverlayPasses(scene, resources, ctx);
    }

    private static void renderOverlayPasses(WorldScene scene, WorldSceneResources resources, FrameRenderContext ctx) {
        if (resources.getCollisionRenderer() != null) {
            if (scene.isShowCollisionMesh()) {
                resources.getCollisionRenderer().render(ctx.projectionArray(), ctx.viewArray(), true);
            }
            if (scene.isShowCollisionMarkers()) {
                renderCollisionMarkers(scene, resources, ctx);
            }
        }
        if (scene.isRenderZoneLines() && resources.getZoneLineRenderer() != null) {
            resources.getZoneLineRenderer().render(ctx.projectionArray(), ctx.viewArray());
        }
        if (scene.isShowWeather() && resources.getWeatherParticleSystem() != null) {
            resources.getWeatherParticleSystem().render(ctx.projectionMatrix(), ctx.viewMatrix(), scene.getWeatherPreset());
        }
    }

    private static void renderCollisionMarkers(WorldScene scene, WorldSceneResources resources, FrameRenderContext ctx) {
        for (SceneActor actor : scene.getActors()) {
            boolean isNpc = actor.getType() == SceneActor.ActorType.NPC;
            float r = isNpc ? 0.95f : 0.20f;
            float g = isNpc ? 0.78f : 0.70f;
            float b = isNpc ? 0.22f : 1.00f;
            resources.getCollisionRenderer().renderRemoteMarker(
                    actor.getX(), actor.getY(), actor.getZ(), actor.getYaw(),
                    r, g, b, ctx.projectionArray(), ctx.viewArray()
            );
        }
    }

    private static boolean shouldRenderActorShadows(
            WorldScene scene,
            WorldSceneResources resources,
            WorldSceneZoneLoader zoneLoader
    ) {
        return scene.isEnableActorShadows()
                && scene.getActorShadowMode() != ActorShadowRenderer.ShadowMode.OFF
                && scene.isShowCharacterModels()
                && resources.getActorShadowRenderer() != null
                && zoneLoader.getLoadedZone() != null
                && zoneLoader.getLoadedZone().collisionSystem() != null
                && !scene.getActors().isEmpty();
    }
}

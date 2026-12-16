package catalyst.client.engine.scene;

import catalyst.client.engine.camera.SceneCamera;
import catalyst.sim.volume.ZoneInteraction;
import catalyst.domain.time.VanadielTime;
import catalyst.domain.character.ActorAppearance;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.CharacterAssetCache;
import catalyst.client.engine.environment.WeatherPreset;
import catalyst.client.engine.world.LoadedZone;
import catalyst.client.engine.world.ZoneEffectParams;
import catalyst.client.engine.render.FontMojiGlRenderer;
import catalyst.client.engine.shadow.ActorShadowRenderer;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unified 3D World Scene Graph and Production Rendering Pipeline.
 * Orchestrates authentic zone geometry, skeletal character actors, sky dome,
 * weather particles, collision mesh, and directed in-game camera controls.
 */
@Slf4j
@Getter
public class WorldScene implements AutoCloseable {

    private final SceneCamera camera;
    private SceneActor localPlayerActor;
    private final Map<Long, SceneActor> actors = new ConcurrentHashMap<>();

    private int currentZoneId = -1;
    private int lastDrawnZoneChunkCount = 0;
    private int lastCulledZoneChunkCount = 0;
    private float elapsedSeconds = 0.0f;

    private LoadedZone loadedZone;
    private List<ZoneInteraction> zoneInteractions = List.of();
    private List<ZoneRenderChunk> zoneRenderChunks = List.of();
    private FontMojiGlRenderer fontMojiGlRenderer;
    private boolean initialized;

    private final CharacterAssetCache characterAssetCache = new CharacterAssetCache();
    private final WorldSceneResources resources = new WorldSceneResources();
    private final WorldSceneZoneLoader zoneLoader = new WorldSceneZoneLoader();
    private final WorldSceneRenderer renderer = new WorldSceneRenderer();

    @Setter private boolean enableActorShadows = true;
    @Setter private ActorShadowRenderer.ShadowMode actorShadowMode = ActorShadowRenderer.ShadowMode.HIGH;
    @Setter private boolean enableShadows = false;
    @Setter private boolean enableSsao = false;

    private WeatherPreset weatherPreset = WeatherPreset.SUNNY;
    @Setter private boolean manualTimeOverride = false;
    @Setter private float manualTimeHour = 12.0f;

    @Setter private boolean showVisualZone = true;
    @Setter private boolean showCharacterModels = true;
    @Setter private boolean showCollisionMesh = false;
    @Setter private boolean showCollisionMarkers = false;
    @Setter private boolean renderZoneLines = true;
    @Setter private boolean showSkyDome = true;
    @Setter private boolean showWeather = true;
    @Setter private boolean enableFog = true;
    @Setter private boolean enableFrustumCulling = true;

    private float clearR = 0.08f;
    private float clearG = 0.10f;
    private float clearB = 0.14f;

    public WorldScene() {
        this(new SceneCamera());
    }

    public WorldScene(SceneCamera camera) {
        this.camera = camera != null ? camera : new SceneCamera();
    }

    public void setClearColor(float r, float g, float b) {
        this.clearR = r;
        this.clearG = g;
        this.clearB = b;
    }

    /**
     * Initializes core GPU shaders, sky dome, particle system, and collision renderer.
     */
    public void init() {
        resources.init(weatherPreset);
        this.fontMojiGlRenderer = resources.getFontMojiGlRenderer();
        this.initialized = resources.isInitialized();
    }

    public void setWeatherPreset(WeatherPreset preset) {
        if (preset == null || preset == this.weatherPreset) {
            return;
        }
        this.weatherPreset = preset;
        resources.setLastSkyWeatherTag("");
        resources.setLastSkyUpdateMinute(Float.NaN);
        if (loadedZone == null) {
            resources.updateSkyPreset(preset);
        }
    }

    public CharacterInstance createCharacterInstance(Path ffxiRoot, RaceGenderConfig race) throws IOException {
        return characterAssetCache.acquireInstance(ffxiRoot, race);
    }

    public CharacterInstance createCharacterInstance(Path ffxiRoot, ActorAppearance appearance) throws IOException {
        return characterAssetCache.acquireInstance(ffxiRoot, appearance);
    }

    /**
     * Disposes and removes all non-local actors from the scene graph.
     */
    public void clearRemoteActors() {
        List<Long> remoteIds = new ArrayList<>();
        for (SceneActor actor : actors.values()) {
            if (!actor.isLocalPlayer() && actor != localPlayerActor) {
                remoteIds.add(actor.getId());
            }
        }
        for (Long id : remoteIds) {
            removeActor(id);
        }
    }

    /**
     * Loads authentic zone geometry, textures, collision system, and zoneline interactions from DAT files.
     */
    public void loadZone(Path ffxiRoot, int zoneId) {
        boolean zoneChanged = this.currentZoneId != -1 && this.currentZoneId != zoneId;
        if (zoneChanged) {
            clearRemoteActors();
            int evicted = characterAssetCache.evictUnusedAssets();
            if (evicted > 0) {
                log.info("WorldScene: Evicted {} unused cached GPU character bundles after zone transition to #{}",
                        evicted, zoneId);
            }
        }
        this.currentZoneId = zoneId;
        this.lastDrawnZoneChunkCount = 0;
        this.lastCulledZoneChunkCount = 0;
        resources.resetSkyTracking();
        zoneLoader.loadZone(ffxiRoot, zoneId, resources);
        this.loadedZone = zoneLoader.getLoadedZone();
        this.zoneInteractions = zoneLoader.getZoneInteractions();
        this.zoneRenderChunks = zoneLoader.getZoneRenderChunks();
    }

    public void replaceLocalPlayerVisual(CharacterInstance nextVisual) {
        if (this.localPlayerActor == null) {
            WorldSceneResources.closeQuietly(nextVisual);
            return;
        }
        this.localPlayerActor.replaceVisualModel(nextVisual);
    }

    public void unloadLocalPlayerVisual() {
        if (this.localPlayerActor != null) {
            this.localPlayerActor.unloadVisualModel();
        }
    }

    public void setLocalPlayer(SceneActor player) {
        SceneActor prevLocal = this.localPlayerActor;
        this.localPlayerActor = player;
        if (player != null) {
            player.setLocalPlayer(true);
            SceneActor prevAtId = actors.put(player.getId(), player);
            if (prevAtId != null && prevAtId != player) {
                prevAtId.close();
            }
        }
        if (prevLocal != null && prevLocal != player) {
            actors.remove(prevLocal.getId(), prevLocal);
            prevLocal.close();
        }
    }

    public void addActor(SceneActor actor) {
        if (actor == null) {
            return;
        }
        SceneActor prev = actors.put(actor.getId(), actor);
        if (prev != null && prev != actor) {
            prev.close();
        }
    }

    public void removeActor(long actorId) {
        SceneActor removed = actors.remove(actorId);
        if (removed != null) {
            if (removed == localPlayerActor) {
                localPlayerActor = null;
            }
            removed.close();
        }
    }

    public SceneActor getActor(long actorId) {
        return actors.get(actorId);
    }

    public Collection<SceneActor> getActors() {
        return Collections.unmodifiableCollection(actors.values());
    }

    /**
     * Steps animations, weather particles, sky dome mesh, camera rig tracking, and environmental time.
     */
    public void update(float dt, VanadielTime time) {
        this.elapsedSeconds += Math.max(0.0f, dt);
        WorldSceneRenderer.updateCameraRig(this, zoneLoader, dt);

        for (SceneActor actor : actors.values()) {
            actor.update(dt);
        }

        resources.updateSkyPreset(weatherPreset);
        if (resources.getWeatherParticleSystem() != null && weatherPreset != null) {
            Vector3f cameraPos = new Vector3f(camera.getEyeX(), camera.getEyeY(), camera.getEyeZ());
            resources.getWeatherParticleSystem().update(dt, cameraPos, weatherPreset);
        }
    }

    /**
     * Executes the unified 3D rendering pipeline into the default framebuffer (0).
     */
    public void render(int viewportWidth, int viewportHeight) {
        int[] stats = renderer.renderToFramebuffer(this, resources, zoneLoader, 0, viewportWidth, viewportHeight);
        this.lastDrawnZoneChunkCount = stats[0];
        this.lastCulledZoneChunkCount = stats[1];
    }

    public byte[] loadZoneBytes(int zoneId) {
        return zoneLoader.loadZoneBytes(zoneId, resources);
    }

    @Override
    public void close() {
        for (SceneActor actor : actors.values()) {
            WorldSceneResources.closeQuietly(actor);
        }
        actors.clear();
        WorldSceneResources.closeQuietly(localPlayerActor);
        localPlayerActor = null;
        characterAssetCache.close();
        zoneLoader.disposeZoneRenderChunks();
        zoneLoader.clearPartitionTree();
        resources.dispose();
        this.loadedZone = null;
        this.zoneInteractions = List.of();
        this.zoneRenderChunks = List.of();
        this.fontMojiGlRenderer = null;
        this.initialized = false;
        this.lastDrawnZoneChunkCount = 0;
        this.lastCulledZoneChunkCount = 0;
        log.info("Disposed WorldScene GPU resources");
    }

    static Matrix4f resolveEffectModelMatrix(
            Matrix4f baseModel,
            ZoneEffectParams.BillboardMode billboardMode,
            Vector3f cameraWorldPos,
            Matrix4f vMat
    ) {
        return WorldSceneEffectRenderer.resolveEffectModelMatrix(baseModel, billboardMode, cameraWorldPos, vMat);
    }
}

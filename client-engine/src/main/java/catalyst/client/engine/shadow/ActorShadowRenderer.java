package catalyst.client.engine.shadow;

import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.render.ActorWorldBounds;
import catalyst.client.engine.render.CharacterShader;
import catalyst.sim.collision.CollisionMap;
import catalyst.sim.collision.CollisionTransform;
import catalyst.sim.geometry.CollisionTriangle;
import catalyst.dat.io.FileTableManager;
import catalyst.client.engine.environment.ZoneEnvironmentTable;
import catalyst.client.engine.environment.ZonePointLight;
import catalyst.client.engine.shader.GlShaderUtil;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import static org.lwjgl.opengl.GL11C.GL_BLEND;
import static org.lwjgl.opengl.GL11C.GL_CCW;
import static org.lwjgl.opengl.GL11C.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11C.GL_CULL_FACE;
import static org.lwjgl.opengl.GL11C.GL_DEPTH_TEST;
import static org.lwjgl.opengl.GL11C.GL_LEQUAL;
import static org.lwjgl.opengl.GL11C.GL_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_ONE;
import static org.lwjgl.opengl.GL11C.GL_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.opengl.GL11C.GL_ONE_MINUS_SRC_COLOR;
import static org.lwjgl.opengl.GL11C.GL_RED;
import static org.lwjgl.opengl.GL11C.GL_SRC_ALPHA;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_BORDER_COLOR;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_S;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_T;
import static org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11C.GL_ZERO;
import static org.lwjgl.opengl.GL11C.glBindTexture;
import static org.lwjgl.opengl.GL11C.glBlendFunc;
import static org.lwjgl.opengl.GL11C.glClear;
import static org.lwjgl.opengl.GL11C.glClearColor;
import static org.lwjgl.opengl.GL11C.glDeleteTextures;
import static org.lwjgl.opengl.GL11C.glDepthFunc;
import static org.lwjgl.opengl.GL11C.glDepthMask;
import static org.lwjgl.opengl.GL11C.glDisable;
import static org.lwjgl.opengl.GL11C.glEnable;
import static org.lwjgl.opengl.GL11C.glFrontFace;
import static org.lwjgl.opengl.GL11C.glGenTextures;
import static org.lwjgl.opengl.GL11C.glTexParameterfv;
import static org.lwjgl.opengl.GL11C.glTexParameteri;
import static org.lwjgl.opengl.GL11C.glViewport;
import static org.lwjgl.opengl.GL12C.glTexImage3D;
import static org.lwjgl.opengl.GL13C.GL_CLAMP_TO_BORDER;
import static org.lwjgl.opengl.GL13C.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13C.GL_TEXTURE1;
import static org.lwjgl.opengl.GL13C.glActiveTexture;
import static org.lwjgl.opengl.GL14C.GL_FUNC_ADD;
import static org.lwjgl.opengl.GL14C.glBlendEquation;
import static org.lwjgl.opengl.GL14C.glBlendFuncSeparate;
import static org.lwjgl.opengl.GL20C.glDeleteProgram;
import static org.lwjgl.opengl.GL20C.glGetUniformLocation;
import static org.lwjgl.opengl.GL20C.glUniform1f;
import static org.lwjgl.opengl.GL20C.glUniform1i;
import static org.lwjgl.opengl.GL20C.glUniform3f;
import static org.lwjgl.opengl.GL20C.glUniformMatrix4fv;
import static org.lwjgl.opengl.GL20C.glUseProgram;
import static org.lwjgl.opengl.GL30C.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30C.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30C.GL_R8;
import static org.lwjgl.opengl.GL30C.GL_TEXTURE_2D_ARRAY;
import static org.lwjgl.opengl.GL30C.glBindFramebuffer;
import static org.lwjgl.opengl.GL30C.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30C.glFramebufferTextureLayer;
import static org.lwjgl.opengl.GL30C.glGenFramebuffers;

/**
 * Authentic retail FFXI per-actor ground shadow renderer matching {@code references/vana-client}
 * ({@code render/shadow.rs} and {@code client/shadows.rs}).
 */
public final class ActorShadowRenderer implements AutoCloseable {

    public enum ShadowMode {
        OFF,
        NORMAL,
        HIGH
    }

    public static final int KAGE_FILE_ID = 0x1b8c;
    public static final int SILHOUETTE_RES = 256;
    public static final int MAX_SILHOUETTES = 16;
    public static final float QUAD_DISTANCE_THRESHOLD = 20.0f;

    private static final float SILHOUETTE_FOV_RAD = 0.19634954f;
    private static final float MAX_CASTER_DISTANCE_SQ = 60.0f * 60.0f;
    private static final float FRUSTUM_CULL_RADIUS = 3.5f;

    private static final String VERTEX_SHADER = """
            #version 460 core

            layout(location=0) in vec3 aPos;

            uniform mat4 uViewProj;
            uniform int uProjMode; // 0 = projected kage blob, 1 = silhouette ground, 2 = flat quad
            uniform vec3 uActorPos;
            uniform vec3 uLightDir;
            uniform float uSizeParam; // blob diameter sb (mode 0/2) or silhouette extent sizeS (mode 1)
            uniform int uLayer;

            out vec2 vUv;
            out float vFalloff;
            flat out int vLayer;

            void main() {
                vec4 clip = uViewProj * vec4(aPos, 1.0);
                clip.z -= 15.0 * 5e-6 * clip.w;
                gl_Position = clip;

                vec3 d = aPos - uActorPos;
                if (uProjMode == 1) {
                    float hl = max(length(uLightDir.xz), 1e-6);
                    float u = dot(d, vec3(uLightDir.z, 0.0, -uLightDir.x) / hl) / max(uSizeParam, 1e-4) + 0.5;
                    // OpenGL FBO origin sits at bottom-left (+clip.y -> v=1), opposite to D3D/wgpu top-left.
                    float v = 0.5 - dot(d, vec3(uLightDir.x, 0.0, uLightDir.z) / hl) / max(uSizeParam, 1e-4);
                    vUv = vec2(u, v);
                    vFalloff = max(0.0, 64.0 - trunc(32.0 * abs(d.y))) / 255.0;
                } else if (uProjMode == 2) {
                    vUv = d.xz / max(uSizeParam, 1e-4) + 0.5;
                    vFalloff = 96.0 / 255.0;
                } else {
                    vUv = d.xz / max(uSizeParam, 1e-4) + 0.5;
                    vFalloff = max(0.0, 96.0 - trunc(48.0 * abs(d.y))) / 255.0;
                }
                vLayer = uLayer;
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 460 core

            uniform sampler2D uKageTex;
            uniform sampler2DArray uSilArray;
            uniform int uProjMode;

            in vec2 vUv;
            in float vFalloff;
            flat in int vLayer;

            out vec4 outColor;

            void main() {
                if (vUv.x <= 0.0 || vUv.x >= 1.0 || vUv.y <= 0.0 || vUv.y >= 1.0 || vFalloff <= 0.0) {
                    discard;
                }
                if (uProjMode == 1) {
                    float t = texture(uSilArray, vec3(vUv, float(vLayer))).r;
                    float s = clamp(t * vFalloff * 2.0, 0.0, 1.0);
                    outColor = vec4(s, s, s, 1.0);
                } else {
                    vec3 t = texture(uKageTex, vUv).rgb;
                    outColor = vec4(clamp(t * vFalloff * 2.0, 0.0, 1.0), 1.0);
                }
            }
            """;

    private final int programId;
    private final int uViewProjLoc;
    private final int uProjModeLoc;
    private final int uActorPosLoc;
    private final int uLightDirLoc;
    private final int uSizeParamLoc;
    private final int uLayerLoc;

    private final int kageTexId;
    private final boolean retailKageTextureLoaded;
    private final int silFboId;
    private final int silArrayTexId;

    private final ShadowBuffer shadowBuffer = new ShadowBuffer();
    private final ShadowGeometry geometry = new ShadowGeometry();
    private final ShadowLightResolver lightResolver = new ShadowLightResolver();
    private final Matrix4f scratchViewProj = new Matrix4f();
    private final FrustumIntersection frustum = new FrustumIntersection();
    private final List<ActorShadowSource> candidates = new ArrayList<>();
    private final List<PreparedShadow> prepared = new ArrayList<>();
    private final List<CollisionTriangle> tempTriangles = new ArrayList<>(128);

    public ActorShadowRenderer(Path ffxiRoot) {
        this(ffxiRoot, null);
    }

    public ActorShadowRenderer(Path ffxiRoot, FileTableManager fileTableManager) {
        this.programId = GlShaderUtil.createProgram(VERTEX_SHADER, FRAGMENT_SHADER, "RetailActorShadowRenderer");
        this.uViewProjLoc = glGetUniformLocation(programId, "uViewProj");
        this.uProjModeLoc = glGetUniformLocation(programId, "uProjMode");
        this.uActorPosLoc = glGetUniformLocation(programId, "uActorPos");
        this.uLightDirLoc = glGetUniformLocation(programId, "uLightDir");
        this.uSizeParamLoc = glGetUniformLocation(programId, "uSizeParam");
        this.uLayerLoc = glGetUniformLocation(programId, "uLayer");

        glUseProgram(programId);
        glUniform1i(glGetUniformLocation(programId, "uKageTex"), 0);
        glUniform1i(glGetUniformLocation(programId, "uSilArray"), 1);
        glUseProgram(0);

        int[] kageResult = ShadowTextureLoader.createKageTexture(ffxiRoot, fileTableManager);
        this.kageTexId = kageResult[0];
        this.retailKageTextureLoaded = kageResult[1] != 0;

        this.silArrayTexId = initSilhouetteTextureArray();
        this.silFboId = glGenFramebuffers();
    }

    public boolean isRetailKageTextureLoaded() {
        return retailKageTextureLoaded;
    }

    public interface ActorShadowSource {
        boolean isVisible();
        boolean isLocalPlayer();
        CharacterInstance getVisualModel();
        float getX();
        float getY();
        float getZ();
        float getYaw();
    }

    private record PreparedShadow(
            ActorShadowSource actor,
            int projMode, // 0 blob, 1 silhouette, 2 quad
            int layer,
            float ax,
            float ay,
            float az,
            Vector3f lightDir,
            float sizeParam,
            Matrix4f lightProj,
            Matrix4f lightView,
            int startVertex,
            int vertexCount
    ) {
    }

    /**
     * Resolves shadow directions, renders skinned silhouettes into the {@code R8} texture array,
     * uploads batched shadow geometry once, and projects shadows with retail {@code GL_ZERO, GL_ONE_MINUS_SRC_COLOR}.
     */
    public void renderShadows(
            int targetFbo,
            int viewportWidth,
            int viewportHeight,
            Matrix4f projMatrix,
            Matrix4f viewMatrix,
            Vector3f cameraPos,
            Collection<? extends ActorShadowSource> actors,
            CharacterShader characterShader,
            CollisionMap collisionMap,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities,
            ZoneEnvironmentTable.ResolvedEnvironment zoneEnv,
            ShadowMode mode
    ) {
        if (mode == ShadowMode.OFF || actors == null || actors.isEmpty() || collisionMap == null || zoneEnv == null) {
            return;
        }
        scratchViewProj.set(projMatrix).mul(viewMatrix);
        frustum.set(scratchViewProj);
        collectVisibleCasters(actors, cameraPos);
        if (candidates.isEmpty()) {
            return;
        }

        int silLayer = prepareCastersAndPackGeometry(
                cameraPos, characterShader, collisionMap, pointLights, pointLightIntensities, zoneEnv, mode
        );
        if (prepared.isEmpty()) {
            return;
        }
        renderSilhouetteLayers(targetFbo, viewportWidth, viewportHeight, characterShader, silLayer);
        shadowBuffer.upload();
        drawProjectedShadows(targetFbo, viewportWidth, viewportHeight);
    }

    private void collectVisibleCasters(Collection<? extends ActorShadowSource> actors, Vector3f cameraPos) {
        candidates.clear();
        for (ActorShadowSource actor : actors) {
            if (actor == null || !actor.isVisible() || actor.getVisualModel() == null) {
                continue;
            }
            if (!actor.isLocalPlayer() && !isCasterInRangeAndFrustum(actor, cameraPos)) {
                continue;
            }
            candidates.add(actor);
        }
        candidates.sort(Comparator
                .comparing((ActorShadowSource a) -> !a.isLocalPlayer())
                .thenComparingDouble(a -> ShadowGeometry.distSq(cameraPos, a.getX(), a.getY(), a.getZ())));
    }

    private boolean isCasterInRangeAndFrustum(ActorShadowSource actor, Vector3f cameraPos) {
        float ax = actor.getX();
        float ay = actor.getY();
        float az = actor.getZ();
        if (ShadowGeometry.distSq(cameraPos, ax, ay, az) > MAX_CASTER_DISTANCE_SQ) {
            return false;
        }
        return geometry.isVisibleInFrustum(frustum, ax, ay, az, FRUSTUM_CULL_RADIUS);
    }

    private int prepareCastersAndPackGeometry(
            Vector3f cameraPos,
            CharacterShader characterShader,
            CollisionMap collisionMap,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities,
            ZoneEnvironmentTable.ResolvedEnvironment zoneEnv,
            ShadowMode mode
    ) {
        prepared.clear();
        shadowBuffer.beginPacking();
        int silLayer = 0;
        Vector3f fallbackLight = zoneEnv.actorLightDir();

        for (ActorShadowSource actor : candidates) {
            PreparedShadow ps = prepareSingleCaster(
                    actor, cameraPos, characterShader, collisionMap, pointLights, pointLightIntensities,
                    fallbackLight, mode, silLayer
            );
            if (ps.projMode() == 1) {
                silLayer++;
            }
            prepared.add(ps);
        }
        return silLayer;
    }

    private PreparedShadow prepareSingleCaster(
            ActorShadowSource actor,
            Vector3f cameraPos,
            CharacterShader characterShader,
            CollisionMap collisionMap,
            List<ZonePointLight> pointLights,
            float[] pointLightIntensities,
            Vector3f fallbackLight,
            ShadowMode mode,
            int silLayer
    ) {
        float ax = actor.getX();
        float ay = actor.getY();
        float az = actor.getZ();
        float camDist = (float) Math.sqrt(ShadowGeometry.distSq(cameraPos, ax, ay, az));
        CollisionTransform floorTx = geometry.findFloorTransformCached(collisionMap, actor, ax, ay, az);
        Vector3f lightDir = lightResolver.resolveShadowLightDirection(
                ax, ay, az, floorTx, pointLights, pointLightIntensities, fallbackLight
        );
        ActorWorldBounds bounds =
                actor.getVisualModel().computePosedWorldBounds(ax, ay, az, actor.getYaw());
        float projectedSize = lightResolver.computeProjectedShadowSize(ax, ay, az, lightDir, bounds);

        boolean wantSilhouette = (mode == ShadowMode.HIGH) && (silLayer < MAX_SILHOUETTES)
                && (characterShader != null) && (camDist < QUAD_DISTANCE_THRESHOLD);
        tempTriangles.clear();
        if (camDist < QUAD_DISTANCE_THRESHOLD) {
            geometry.appendNearbyShadowTriangles(collisionMap, ax, ay, az, projectedSize, wantSilhouette, tempTriangles);
        }

        if (tempTriangles.isEmpty() || camDist >= QUAD_DISTANCE_THRESHOLD) {
            float sb = (projectedSize * (5.0f / 9.0f)) / 3.0f;
            int startVertex = shadowBuffer.packQuad(ax, ay, az, sb);
            return new PreparedShadow(actor, 2, 0, ax, ay, az, lightDir, sb, null, null, startVertex, 6);
        }
        int startVertex = shadowBuffer.packTriangles(tempTriangles);
        int vertexCount = tempTriangles.size() * 3;
        if (wantSilhouette) {
            Matrix4f lightProj = new Matrix4f().setPerspective(SILHOUETTE_FOV_RAD, 1.0f, 0.1f, 2000.0f);
            Matrix4f lightView = new Matrix4f().setLookAt(
                    ax - 12.0f * projectedSize * lightDir.x,
                    ay - 12.0f * projectedSize * lightDir.y,
                    az - 12.0f * projectedSize * lightDir.z,
                    ax, ay, az, 0.0f, -1.0f, 0.0f
            );
            return new PreparedShadow(actor, 1, silLayer, ax, ay, az, lightDir, projectedSize * 2.4f,
                    lightProj, lightView, startVertex, vertexCount);
        }
        float sb = (projectedSize * (5.0f / 9.0f)) / 3.0f;
        return new PreparedShadow(actor, 0, 0, ax, ay, az, lightDir, sb, null, null, startVertex, vertexCount);
    }

    private void renderSilhouetteLayers(
            int targetFbo,
            int viewportWidth,
            int viewportHeight,
            CharacterShader characterShader,
            int silLayerCount
    ) {
        if (silLayerCount <= 0 || characterShader == null) {
            return;
        }
        glBindFramebuffer(GL_FRAMEBUFFER, silFboId);
        glViewport(0, 0, SILHOUETTE_RES, SILHOUETTE_RES);
        glDisable(GL_BLEND);
        glDisable(GL_DEPTH_TEST);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);

        for (PreparedShadow ps : prepared) {
            if (ps.projMode() != 1) {
                continue;
            }
            glFramebufferTextureLayer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, silArrayTexId, 0, ps.layer());
            glClear(GL_COLOR_BUFFER_BIT);
            ps.actor().getVisualModel().renderSilhouette(
                    characterShader, ps.lightProj(), ps.lightView(),
                    ps.ax(), ps.ay(), ps.az(), ps.actor().getYaw()
            );
        }

        characterShader.bind();
        characterShader.setSilhouetteMode(false);
        glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
        glViewport(0, 0, viewportWidth, viewportHeight);
    }

    private void drawProjectedShadows(int targetFbo, int viewportWidth, int viewportHeight) {
        glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
        glViewport(0, 0, viewportWidth, viewportHeight);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glEnable(GL_BLEND);
        glBlendEquation(GL_FUNC_ADD);
        glBlendFuncSeparate(GL_ZERO, GL_ONE_MINUS_SRC_COLOR, GL_ZERO, GL_ONE);

        glUseProgram(programId);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            glUniformMatrix4fv(uViewProjLoc, false, scratchViewProj.get(stack.mallocFloat(16)));
        }
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, kageTexId);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D_ARRAY, silArrayTexId);
        glActiveTexture(GL_TEXTURE0);

        for (PreparedShadow ps : prepared) {
            if (ps.vertexCount() <= 0) {
                continue;
            }
            glUniform1i(uProjModeLoc, ps.projMode());
            glUniform3f(uActorPosLoc, ps.ax(), ps.ay(), ps.az());
            glUniform3f(uLightDirLoc, ps.lightDir().x, ps.lightDir().y, ps.lightDir().z);
            glUniform1f(uSizeParamLoc, ps.sizeParam());
            glUniform1i(uLayerLoc, ps.layer());
            shadowBuffer.drawBatch(ps.projMode(), ps.startVertex(), ps.vertexCount());
        }

        shadowBuffer.unbind();
        glUseProgram(0);
        glDisable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(true);
        glEnable(GL_CULL_FACE);
        glFrontFace(GL_CCW);
    }

    private static int initSilhouetteTextureArray() {
        int texId = glGenTextures();
        glBindTexture(GL_TEXTURE_2D_ARRAY, texId);
        glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_R8, SILHOUETTE_RES, SILHOUETTE_RES, MAX_SILHOUETTES,
                0, GL_RED, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
        glTexParameterfv(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_BORDER_COLOR, new float[]{0f, 0f, 0f, 0f});
        glBindTexture(GL_TEXTURE_2D_ARRAY, 0);
        return texId;
    }

    @Override
    public void close() {
        shadowBuffer.close();
        glDeleteFramebuffers(silFboId);
        glDeleteTextures(silArrayTexId);
        glDeleteTextures(kageTexId);
        glDeleteProgram(programId);
    }
}

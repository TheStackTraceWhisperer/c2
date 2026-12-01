package com.example.client.desktop.renderer;

import com.example.asset.collision.CollisionMap;
import com.example.asset.geometry.RayHit;
import com.example.asset.geometry.Vector3f;
import com.example.asset.interaction.ZoneInteraction;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Optional;

/**
 * Lightweight OpenGL 4.6 core {@code GL_LINES} renderer for active retail zone lines.
 * Samples the floor {@link CollisionMap} across each non-Mog-House zone line's crossing span
 * (offset {@code -0.05f} upward in native FFXI {@code -Y = Up} coordinates to avoid Z-fighting)
 * and renders a crisp 1-pixel threshold line with subtle boundary ticks.
 */
@Slf4j
public class ZoneLineRenderer implements AutoCloseable {

    static final float FLOOR_OFFSET_UP_Y = -0.05f;
    static final float SAMPLE_STEP_METERS = 0.5f;
    static final int MIN_SPAN_SEGMENTS = 8;
    static final int MAX_SPAN_SEGMENTS = 64;
    static final float TICK_HALF_DEPTH_CAP = 0.75f;
    static final float TICK_HEIGHT_UP_Y = -0.60f;
    static final int FLOATS_PER_VERTEX = 7; // x, y, z, r, g, b, a

    private static final float LINE_R = 0.20f;
    private static final float LINE_G = 0.95f;
    private static final float LINE_B = 1.00f;
    private static final float LINE_A = 0.95f;
    private static final float TICK_A = 0.55f;

    private static final String VERTEX_SHADER_SRC = """
            #version 460 core
            layout (location = 0) in vec3 aPos;
            layout (location = 1) in vec4 aColor;

            uniform mat4 uProjection;
            uniform mat4 uView;

            out vec4 vColor;

            void main() {
                vColor = aColor;
                gl_Position = uProjection * uView * vec4(aPos, 1.0);
            }
            """;

    private static final String FRAGMENT_SHADER_SRC = """
            #version 460 core
            in vec4 vColor;
            out vec4 FragColor;

            void main() {
                FragColor = vColor;
            }
            """;

    private int shaderProgram = 0;
    private int uProjectionLoc = -1;
    private int uViewLoc = -1;
    private int vaoId = 0;
    private int vboId = 0;
    private int vertexCount = 0;

    public void init() {
        if (shaderProgram != 0) {
            return;
        }
        shaderProgram = createShaderProgram(VERTEX_SHADER_SRC, FRAGMENT_SHADER_SRC);
        uProjectionLoc = GL20.glGetUniformLocation(shaderProgram, "uProjection");
        uViewLoc = GL20.glGetUniformLocation(shaderProgram, "uView");
        log.info("ZoneLineRenderer initialized with shader program id: {}", shaderProgram);
    }

    /**
     * Pure CPU vertex builder for all active real (non-Mog-House) zone lines.
     * Emits interleaved {@code (x, y, z, r, g, b, a)} pairs for {@code GL_LINES}.
     */
    public static float[] buildZoneLineVertices(List<ZoneInteraction> interactions, CollisionMap collisionMap) {
        if (interactions == null || interactions.isEmpty()) {
            return new float[0];
        }

        FloatArrayBuilder builder = new FloatArrayBuilder(512);
        for (ZoneInteraction zi : interactions) {
            if (zi == null || !zi.isZoneLine() || zi.isMogHouse() || zi.getTargetZoneId() == null) {
                continue;
            }
            appendZoneLine(builder, zi, collisionMap);
        }
        return builder.toArray();
    }

    private static void appendZoneLine(FloatArrayBuilder out, ZoneInteraction zi, CollisionMap collisionMap) {
        Vector3f pos = zi.getPosition();
        Vector3f ori = zi.getOrientation();
        Vector3f size = zi.getSize();
        if (pos == null || ori == null || size == null) {
            return;
        }

        float cx = pos.x();
        float cy = pos.y();
        float cz = pos.z();
        float oriY = ori.y();
        float cos = (float) Math.cos(oriY);
        float sin = (float) Math.sin(oriY);

        // Verified FFXI local-to-world horizontal basis:
        // local +X -> (cos, -sin), local +Z -> (sin, cos)
        float sizeX = Math.abs(size.x());
        float sizeZ = Math.abs(size.z());
        float spanDirX;
        float spanDirZ;
        float normDirX;
        float normDirZ;
        float halfSpan;
        float halfDepth;

        if (sizeX >= sizeZ) {
            spanDirX = cos;
            spanDirZ = -sin;
            normDirX = sin;
            normDirZ = cos;
            halfSpan = Math.max(0.5f, sizeX * 0.5f);
            halfDepth = Math.max(0.5f, sizeZ * 0.5f);
        } else {
            spanDirX = sin;
            spanDirZ = cos;
            normDirX = cos;
            normDirZ = -sin;
            halfSpan = Math.max(0.5f, sizeZ * 0.5f);
            halfDepth = Math.max(0.5f, sizeX * 0.5f);
        }

        int segments = Math.clamp((int) Math.ceil((halfSpan * 2.0f) / SAMPLE_STEP_METERS), MIN_SPAN_SEGMENTS, MAX_SPAN_SEGMENTS);
        float[] xs = new float[segments + 1];
        float[] ys = new float[segments + 1];
        float[] zs = new float[segments + 1];

        for (int i = 0; i <= segments; i++) {
            float frac = (float) i / (float) segments;
            float t = -halfSpan + (2.0f * halfSpan * frac);
            float wx = cx + spanDirX * t;
            float wz = cz + spanDirZ * t;
            float floorY = sampleFloorY(collisionMap, wx, cy, wz);
            xs[i] = wx;
            ys[i] = floorY + FLOOR_OFFSET_UP_Y;
            zs[i] = wz;
        }

        // Main 1px crossing threshold segments
        for (int i = 0; i < segments; i++) {
            out.addSegment(
                    xs[i], ys[i], zs[i],
                    xs[i + 1], ys[i + 1], zs[i + 1],
                    LINE_R, LINE_G, LINE_B, LINE_A
            );
        }

        // Subtle 1px boundary ticks at each threshold endpoint
        float tickDepth = Math.min(halfDepth, TICK_HALF_DEPTH_CAP);
        int[] endIndices = {0, segments};
        for (int idx : endIndices) {
            float ex = xs[idx];
            float ey = ys[idx];
            float ez = zs[idx];

            float nx0 = ex - normDirX * tickDepth;
            float nz0 = ez - normDirZ * tickDepth;
            float ny0 = sampleFloorY(collisionMap, nx0, cy, nz0) + FLOOR_OFFSET_UP_Y;
            float nx1 = ex + normDirX * tickDepth;
            float nz1 = ez + normDirZ * tickDepth;
            float ny1 = sampleFloorY(collisionMap, nx1, cy, nz1) + FLOOR_OFFSET_UP_Y;
            out.addSegment(nx0, ny0, nz0, nx1, ny1, nz1, LINE_R, LINE_G, LINE_B, TICK_A);

            // Subtle vertical endpoint post (-Y = Up in FFXI)
            out.addSegment(ex, ey, ez, ex, ey + TICK_HEIGHT_UP_Y, ez, LINE_R, LINE_G, LINE_B, TICK_A);
        }
    }

    private static float sampleFloorY(CollisionMap collisionMap, float x, float fallbackY, float z) {
        if (collisionMap == null) {
            return fallbackY;
        }
        Optional<RayHit> hit = collisionMap.raycastFloor(new Vector3f(x, fallbackY, z), 8.0f, 32.0f, true);
        if (hit.isPresent() && Float.isFinite(hit.get().point().y())) {
            return hit.get().point().y();
        }
        return fallbackY;
    }

    public void upload(List<ZoneInteraction> interactions, CollisionMap collisionMap) {
        float[] vertices = buildZoneLineVertices(interactions, collisionMap);
        this.vertexCount = vertices.length / FLOATS_PER_VERTEX;
        if (this.vertexCount == 0) {
            return;
        }

        FloatBuffer buffer = BufferUtils.createFloatBuffer(vertices.length);
        buffer.put(vertices).flip();

        if (vaoId == 0) {
            vaoId = GL30.glGenVertexArrays();
        }
        if (vboId == 0) {
            vboId = GL15.glGenBuffers();
        }

        GL30.glBindVertexArray(vaoId);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, GL15.GL_STATIC_DRAW);

        int stride = FLOATS_PER_VERTEX * Float.BYTES;
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, stride, 3 * Float.BYTES);
        GL20.glEnableVertexAttribArray(1);

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        log.info("ZoneLineRenderer uploaded {} line vertices ({} segments)", vertexCount, vertexCount / 2);
    }

    public void clear() {
        this.vertexCount = 0;
    }

    public void render(float[] projectionMatrix, float[] viewMatrix) {
        if (shaderProgram == 0 || vaoId == 0 || vertexCount == 0) {
            return;
        }

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glLineWidth(1.0f);

        GL20.glUseProgram(shaderProgram);
        GL20.glUniformMatrix4fv(uProjectionLoc, false, projectionMatrix);
        GL20.glUniformMatrix4fv(uViewLoc, false, viewMatrix);

        GL30.glBindVertexArray(vaoId);
        GL11.glDrawArrays(GL11.GL_LINES, 0, vertexCount);
        GL30.glBindVertexArray(0);

        GL20.glUseProgram(0);
        GL11.glDisable(GL11.GL_BLEND);
    }

    @Override
    public void close() {
        vertexCount = 0;
        if (vaoId != 0) {
            GL30.glDeleteVertexArrays(vaoId);
            vaoId = 0;
        }
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        if (shaderProgram != 0) {
            GL20.glDeleteProgram(shaderProgram);
            shaderProgram = 0;
        }
    }

    private static int createShaderProgram(String vertexSrc, String fragmentSrc) {
        int vertexShader = 0;
        int fragmentShader = 0;
        int program = 0;
        boolean linked = false;
        try {
            vertexShader = compileShader(GL20.GL_VERTEX_SHADER, vertexSrc);
            fragmentShader = compileShader(GL20.GL_FRAGMENT_SHADER, fragmentSrc);

            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vertexShader);
            GL20.glAttachShader(program, fragmentShader);
            GL20.glLinkProgram(program);

            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                String infoLog = GL20.glGetProgramInfoLog(program);
                throw new IllegalStateException("Failed to link ZoneLineRenderer shader: " + infoLog);
            }
            linked = true;
            return program;
        } finally {
            if (vertexShader != 0) {
                GL20.glDeleteShader(vertexShader);
            }
            if (fragmentShader != 0) {
                GL20.glDeleteShader(fragmentShader);
            }
            if (!linked && program != 0) {
                GL20.glDeleteProgram(program);
            }
        }
    }

    private static int compileShader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);

        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String infoLog = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("Failed to compile ZoneLineRenderer shader (" + type + "): " + infoLog);
        }
        return shader;
    }

    private static final class FloatArrayBuilder {
        private float[] data;
        private int size;

        FloatArrayBuilder(int initialCapacity) {
            this.data = new float[Math.max(16, initialCapacity)];
        }

        void addSegment(
                float x0, float y0, float z0,
                float x1, float y1, float z1,
                float r, float g, float b, float a) {
            ensureCapacity(size + 14);
            data[size++] = x0;
            data[size++] = y0;
            data[size++] = z0;
            data[size++] = r;
            data[size++] = g;
            data[size++] = b;
            data[size++] = a;

            data[size++] = x1;
            data[size++] = y1;
            data[size++] = z1;
            data[size++] = r;
            data[size++] = g;
            data[size++] = b;
            data[size++] = a;
        }

        private void ensureCapacity(int minCapacity) {
            if (minCapacity <= data.length) {
                return;
            }
            int newCap = Math.max(minCapacity, data.length * 2);
            float[] next = new float[newCap];
            System.arraycopy(data, 0, next, 0, size);
            data = next;
        }

        float[] toArray() {
            float[] result = new float[size];
            System.arraycopy(data, 0, result, 0, size);
            return result;
        }
    }
}

package catalyst.client.engine.render;

import catalyst.sim.collision.CollisionMap;
import catalyst.sim.volume.ZoneInteraction;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * Lightweight OpenGL 4.6 core {@code GL_LINES} renderer for active retail zone lines.
 * Samples the floor {@link CollisionMap} across each non-Mog-House zone line's crossing span
 * (offset {@code -0.05f} upward in native FFXI {@code -Y = Up} coordinates to avoid Z-fighting)
 * and renders a crisp 1-pixel threshold line with subtle boundary ticks.
 */
@Slf4j
public class ZoneLineRenderer implements AutoCloseable {

    static final float FLOOR_OFFSET_UP_Y = ZoneLineGeometryBuilder.FLOOR_OFFSET_UP_Y;
    static final float SAMPLE_STEP_METERS = ZoneLineGeometryBuilder.SAMPLE_STEP_METERS;
    static final int MIN_SPAN_SEGMENTS = ZoneLineGeometryBuilder.MIN_SPAN_SEGMENTS;
    static final int MAX_SPAN_SEGMENTS = ZoneLineGeometryBuilder.MAX_SPAN_SEGMENTS;
    static final float TICK_HALF_DEPTH_CAP = ZoneLineGeometryBuilder.TICK_HALF_DEPTH_CAP;
    static final float TICK_HEIGHT_UP_Y = ZoneLineGeometryBuilder.TICK_HEIGHT_UP_Y;
    static final int FLOATS_PER_VERTEX = ZoneLineGeometryBuilder.FLOATS_PER_VERTEX;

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
        return ZoneLineGeometryBuilder.buildZoneLineVertices(interactions, collisionMap);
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
}

package catalyst.client.engine.environment;

import catalyst.client.engine.shader.GlShaderUtil;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL33C.GL_BLEND;
import static org.lwjgl.opengl.GL33C.GL_DYNAMIC_DRAW;
import static org.lwjgl.opengl.GL33C.GL_FLOAT;
import static org.lwjgl.opengl.GL33C.GL_LINES;
import static org.lwjgl.opengl.GL33C.GL_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.opengl.GL33C.GL_SRC_ALPHA;
import static org.lwjgl.opengl.GL33C.glBindBuffer;
import static org.lwjgl.opengl.GL33C.glBindVertexArray;
import static org.lwjgl.opengl.GL33C.glBlendFunc;
import static org.lwjgl.opengl.GL33C.glBufferData;
import static org.lwjgl.opengl.GL33C.glBufferSubData;
import static org.lwjgl.opengl.GL33C.glDeleteBuffers;
import static org.lwjgl.opengl.GL33C.glDeleteProgram;
import static org.lwjgl.opengl.GL33C.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL33C.glDepthMask;
import static org.lwjgl.opengl.GL33C.glDisable;
import static org.lwjgl.opengl.GL33C.glDrawArrays;
import static org.lwjgl.opengl.GL33C.glEnable;
import static org.lwjgl.opengl.GL33C.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL33C.glGenBuffers;
import static org.lwjgl.opengl.GL33C.glGenVertexArrays;
import static org.lwjgl.opengl.GL33C.glGetUniformLocation;
import static org.lwjgl.opengl.GL33C.glUniformMatrix4fv;
import static org.lwjgl.opengl.GL33C.glUseProgram;
import static org.lwjgl.opengl.GL33C.glVertexAttribPointer;

/**
 * Package-private OpenGL line-streak renderer for {@link WeatherParticleSystem}.
 */
final class WeatherStreakRenderer implements AutoCloseable {

    private static final String PARTICLE_VERT_SRC = """
            #version 460 core
            layout (location = 0) in vec3 aPos;
            layout (location = 1) in vec4 aColor;

            uniform mat4 uProjMatrix;
            uniform mat4 uViewMatrix;

            out vec4 vColor;

            void main() {
                vColor = aColor;
                gl_Position = uProjMatrix * uViewMatrix * vec4(aPos, 1.0);
            }
            """;

    private static final String PARTICLE_FRAG_SRC = """
            #version 460 core
            in vec4 vColor;
            out vec4 FragColor;

            void main() {
                FragColor = vColor;
            }
            """;

    private final int shaderProgram;
    private final int uProjLoc;
    private final int uViewLoc;
    private final int vaoId;
    private final int vboId;
    private final ByteBuffer vertexBuffer;

    WeatherStreakRenderer(int maxParticles) {
        this.shaderProgram = GlShaderUtil.createProgram(PARTICLE_VERT_SRC, PARTICLE_FRAG_SRC, "WeatherParticleSystem");
        this.uProjLoc = glGetUniformLocation(shaderProgram, "uProjMatrix");
        this.uViewLoc = glGetUniformLocation(shaderProgram, "uViewMatrix");
        this.vertexBuffer = BufferUtils.createByteBuffer(maxParticles * 2 * 28);

        this.vaoId = glGenVertexArrays();
        this.vboId = glGenBuffers();
        glBindVertexArray(vaoId);
        glBindBuffer(GL_ARRAY_BUFFER, vboId);
        glBufferData(GL_ARRAY_BUFFER, (long) maxParticles * 2 * 28, GL_DYNAMIC_DRAW);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 28, 0);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(1, 4, GL_FLOAT, false, 28, 12);
        glEnableVertexAttribArray(1);
        glBindVertexArray(0);
    }

    void render(
            Matrix4f projMatrix,
            Matrix4f viewMatrix,
            WeatherPreset.WeatherEffectType effect,
            int activeCount,
            float[] posX,
            float[] posY,
            float[] posZ,
            float[] velX,
            float[] velY,
            float[] velZ,
            float[] length
    ) {
        Vector4f col0 = headColor(effect);
        Vector4f col1 = tailColor(effect);
        fillVertexBuffer(activeCount, col0, col1, posX, posY, posZ, velX, velY, velZ, length);

        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(false);
        glUseProgram(shaderProgram);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            glUniformMatrix4fv(uProjLoc, false, projMatrix.get(stack.mallocFloat(16)));
            glUniformMatrix4fv(uViewLoc, false, viewMatrix.get(stack.mallocFloat(16)));
        }

        glBindVertexArray(vaoId);
        glBindBuffer(GL_ARRAY_BUFFER, vboId);
        glBufferSubData(GL_ARRAY_BUFFER, 0, vertexBuffer);
        glDrawArrays(GL_LINES, 0, activeCount * 2);

        glBindVertexArray(0);
        glUseProgram(0);
        glDepthMask(true);
        glDisable(GL_BLEND);
    }

    private void fillVertexBuffer(
            int activeCount,
            Vector4f col0,
            Vector4f col1,
            float[] posX,
            float[] posY,
            float[] posZ,
            float[] velX,
            float[] velY,
            float[] velZ,
            float[] length
    ) {
        vertexBuffer.clear();
        for (int i = 0; i < activeCount; i++) {
            float x0 = posX[i];
            float y0 = posY[i];
            float z0 = posZ[i];
            float len = length[i];
            float vx = velX[i];
            float vy = velY[i];
            float vz = velZ[i];
            float speed = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
            if (speed > 1e-4f) {
                vx = (vx / speed) * len;
                vy = (vy / speed) * len;
                vz = (vz / speed) * len;
            } else {
                vx = 0f;
                vy = len;
                vz = 0f;
            }
            vertexBuffer.putFloat(x0).putFloat(y0).putFloat(z0);
            vertexBuffer.putFloat(col0.x).putFloat(col0.y).putFloat(col0.z).putFloat(col0.w);
            vertexBuffer.putFloat(x0 - vx).putFloat(y0 - vy).putFloat(z0 - vz);
            vertexBuffer.putFloat(col1.x).putFloat(col1.y).putFloat(col1.z).putFloat(col1.w);
        }
        vertexBuffer.flip();
    }

    private static Vector4f headColor(WeatherPreset.WeatherEffectType effect) {
        return switch (effect) {
            case RAIN -> new Vector4f(0.70f, 0.78f, 0.88f, 0.40f);
            case HEAVY_RAIN, THUNDERSTORM -> new Vector4f(0.80f, 0.85f, 0.95f, 0.55f);
            case SNOW -> new Vector4f(0.95f, 0.98f, 1.00f, 0.85f);
            case BLIZZARD -> new Vector4f(0.98f, 0.98f, 1.00f, 0.90f);
            case SANDSTORM, DUST_STORM -> new Vector4f(0.85f, 0.72f, 0.48f, 0.60f);
            default -> new Vector4f(1f, 1f, 1f, 0.5f);
        };
    }

    private static Vector4f tailColor(WeatherPreset.WeatherEffectType effect) {
        return switch (effect) {
            case RAIN -> new Vector4f(0.55f, 0.65f, 0.80f, 0.10f);
            case HEAVY_RAIN, THUNDERSTORM -> new Vector4f(0.65f, 0.75f, 0.90f, 0.15f);
            case SNOW -> new Vector4f(0.85f, 0.92f, 1.00f, 0.40f);
            case BLIZZARD -> new Vector4f(0.88f, 0.94f, 1.00f, 0.50f);
            case SANDSTORM, DUST_STORM -> new Vector4f(0.65f, 0.52f, 0.32f, 0.20f);
            default -> new Vector4f(1f, 1f, 1f, 0.1f);
        };
    }

    @Override
    public void close() {
        if (vboId != 0) {
            glDeleteBuffers(vboId);
        }
        if (vaoId != 0) {
            glDeleteVertexArrays(vaoId);
        }
        if (shaderProgram != 0) {
            glDeleteProgram(shaderProgram);
        }
    }
}

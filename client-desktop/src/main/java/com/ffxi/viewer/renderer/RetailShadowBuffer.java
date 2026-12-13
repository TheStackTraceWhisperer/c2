package com.ffxi.viewer.renderer;

import com.example.asset.geometry.CollisionTriangle;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.List;

import static org.lwjgl.opengl.GL11C.GL_FLOAT;
import static org.lwjgl.opengl.GL11C.GL_TRIANGLES;
import static org.lwjgl.opengl.GL11C.glDrawArrays;
import static org.lwjgl.opengl.GL15C.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15C.GL_STREAM_DRAW;
import static org.lwjgl.opengl.GL15C.glBindBuffer;
import static org.lwjgl.opengl.GL15C.glBufferData;
import static org.lwjgl.opengl.GL15C.glBufferSubData;
import static org.lwjgl.opengl.GL15C.glDeleteBuffers;
import static org.lwjgl.opengl.GL15C.glGenBuffers;
import static org.lwjgl.opengl.GL20C.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20C.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30C.glBindVertexArray;
import static org.lwjgl.opengl.GL30C.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30C.glGenVertexArrays;

/**
 * Package-private batched GPU VAO/VBO uploader and drawer for actor shadow triangles and blobs/quads.
 */
final class RetailShadowBuffer implements AutoCloseable {

    private final int triVaoId;
    private final int triVboId;
    private int triVboCapacityFloats = 4096 * 3;
    private FloatBuffer triScratch = BufferUtils.createFloatBuffer(triVboCapacityFloats);

    private final int quadVaoId;
    private final int quadVboId;
    private int quadVboCapacityFloats = 64 * 6 * 3;
    private FloatBuffer quadScratch = BufferUtils.createFloatBuffer(quadVboCapacityFloats);

    private int boundVao;

    RetailShadowBuffer() {
        int[] triBuf = initStreamVao(triVboCapacityFloats);
        this.triVaoId = triBuf[0];
        this.triVboId = triBuf[1];

        int[] quadBuf = initStreamVao(quadVboCapacityFloats);
        this.quadVaoId = quadBuf[0];
        this.quadVboId = quadBuf[1];
    }

    void beginPacking() {
        triScratch.clear();
        quadScratch.clear();
    }

    int packTriangles(List<CollisionTriangle> triangles) {
        int startVertex = triScratch.position() / 3;
        triScratch = ensureCapacity(triScratch, triScratch.position() + triangles.size() * 9);
        for (CollisionTriangle tri : triangles) {
            putTriVertex(triScratch, tri.v0());
            putTriVertex(triScratch, tri.v1());
            putTriVertex(triScratch, tri.v2());
        }
        return startVertex;
    }

    int packQuad(float ax, float ay, float az, float sb) {
        int startVertex = quadScratch.position() / 3;
        quadScratch = ensureCapacity(quadScratch, quadScratch.position() + 18);
        float y = ay - 0.001f;
        float x0 = ax - sb;
        float x1 = ax + sb;
        float z0 = az - sb;
        float z1 = az + sb;
        quadScratch.put(x0).put(y).put(z1);
        quadScratch.put(x1).put(y).put(z1);
        quadScratch.put(x0).put(y).put(z0);
        quadScratch.put(x1).put(y).put(z1);
        quadScratch.put(x1).put(y).put(z0);
        quadScratch.put(x0).put(y).put(z0);
        return startVertex;
    }

    void upload() {
        triScratch.flip();
        quadScratch.flip();
        if (triScratch.remaining() > 0) {
            triVboCapacityFloats = uploadBufferStream(triVboId, triScratch, triVboCapacityFloats);
        }
        if (quadScratch.remaining() > 0) {
            quadVboCapacityFloats = uploadBufferStream(quadVboId, quadScratch, quadVboCapacityFloats);
        }
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        boundVao = 0;
    }

    void drawBatch(int projMode, int startVertex, int vertexCount) {
        int targetVao = (projMode == 2) ? quadVaoId : triVaoId;
        if (boundVao != targetVao) {
            glBindVertexArray(targetVao);
            boundVao = targetVao;
        }
        glDrawArrays(GL_TRIANGLES, startVertex, vertexCount);
    }

    void unbind() {
        boundVao = 0;
        glBindVertexArray(0);
    }

    @Override
    public void close() {
        glDeleteBuffers(triVboId);
        glDeleteVertexArrays(triVaoId);
        glDeleteBuffers(quadVboId);
        glDeleteVertexArrays(quadVaoId);
    }

    private static int uploadBufferStream(int vboId, FloatBuffer data, int currentCapacityFloats) {
        int neededFloats = data.remaining();
        int nextCapacity = (neededFloats <= currentCapacityFloats)
                ? currentCapacityFloats
                : Math.max(neededFloats, currentCapacityFloats * 2);
        glBindBuffer(GL_ARRAY_BUFFER, vboId);
        glBufferData(GL_ARRAY_BUFFER, (long) nextCapacity * Float.BYTES, GL_STREAM_DRAW);
        glBufferSubData(GL_ARRAY_BUFFER, 0L, data);
        return nextCapacity;
    }

    private static FloatBuffer ensureCapacity(FloatBuffer buf, int neededFloats) {
        if (buf.capacity() >= neededFloats) {
            return buf;
        }
        FloatBuffer next = BufferUtils.createFloatBuffer(Math.max(neededFloats, buf.capacity() * 2));
        buf.flip();
        next.put(buf);
        return next;
    }

    private static void putTriVertex(FloatBuffer buf, com.example.asset.geometry.Vector3f v) {
        buf.put(v.x()).put(v.y()).put(v.z());
    }

    private static int[] initStreamVao(int capacityFloats) {
        int vao = glGenVertexArrays();
        int vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, (long) capacityFloats * Float.BYTES, GL_STREAM_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 3 * Float.BYTES, 0L);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        return new int[]{vao, vbo};
    }
}

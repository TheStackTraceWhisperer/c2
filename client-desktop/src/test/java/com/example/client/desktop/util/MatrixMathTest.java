package com.example.client.desktop.util;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class MatrixMathTest {

    private static final float EPSILON = 1e-4f;

    @Test
    void testProjectToScreenCenterBehindAndOffscreen() {
        float[] proj = new Matrix4f()
                .perspective((float) Math.toRadians(60.0f), 16.0f / 9.0f, 0.1f, 1000.0f)
                .get(new float[16]);
        float[] view = new Matrix4f()
                .lookAt(0f, 0f, 10f, 0f, 0f, 0f, 0f, 1f, 0f)
                .get(new float[16]);

        float[] center = MatrixMath.projectToScreen(0f, 0f, 0f, proj, view, 1280, 720);
        assertNotNull(center);
        assertEquals(640.0f, center[0], 0.1f);
        assertEquals(360.0f, center[1], 0.1f);
        assertEquals(10.0f, center[2], EPSILON);

        assertNull(MatrixMath.projectToScreen(0f, 0f, 20f, proj, view, 1280, 720),
                "Point behind camera must return null");
        assertNull(MatrixMath.projectToScreen(500f, 0f, 0f, proj, view, 1280, 720),
                "Point outside frustum must return null");
    }
}

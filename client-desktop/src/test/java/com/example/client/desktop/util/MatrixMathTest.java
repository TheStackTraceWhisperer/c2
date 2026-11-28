package com.example.client.desktop.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatrixMathTest {

    private static final float EPSILON = 1e-4f;

    @Test
    void testPerspectiveMatrix() {
        float fovY = 60.0f;
        float aspect = 16.0f / 9.0f;
        float near = 0.1f;
        float far = 1000.0f;
        float[] p = MatrixMath.perspective(fovY, aspect, near, far);
        assertEquals(16, p.length);

        float expectedF = 1.0f / (float) Math.tan(Math.toRadians(fovY) * 0.5);
        assertEquals(expectedF / aspect, p[0], EPSILON);
        assertEquals(expectedF, p[5], EPSILON);
        assertEquals((far + near) / (near - far), p[10], EPSILON);
        assertEquals(-1.0f, p[11], EPSILON);
        assertEquals((2.0f * far * near) / (near - far), p[14], EPSILON);
        assertEquals(0.0f, p[15], EPSILON);
    }

    @Test
    void testProjectToScreenCenterBehindAndOffscreen() {
        float[] proj = MatrixMath.perspective(60.0f, 16.0f / 9.0f, 0.1f, 1000.0f);
        float[] view = MatrixMath.lookAt(0f, 0f, 10f, 0f, 0f, 0f, 0f, 1f, 0f);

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

    @Test
    void testLookAtMatrixLookingAlongNegativeZ() {
        // Eye at (0, 0, 10), looking at (0, 0, 0), up is (0, 1, 0)
        float[] v = MatrixMath.lookAt(0f, 0f, 10f, 0f, 0f, 0f, 0f, 1f, 0f);
        assertEquals(16, v.length);

        // Right vector should be along +X
        assertEquals(1.0f, v[0], EPSILON);
        // Up vector should be along +Y
        assertEquals(1.0f, v[5], EPSILON);
        // Forward (look direction) is -Z, so -forward is +Z
        assertEquals(1.0f, v[10], EPSILON);
        // Translation z offset
        assertEquals(-10.0f, v[14], EPSILON);
    }

    @Test
    void testModelMatrixTranslationAndRotation() {
        // At yaw 0 (North / +Z), character faces +Z.
        float[] m = MatrixMath.modelMatrix(5.0f, 10.0f, -20.0f, 0.0f);
        assertEquals(16, m.length);
        assertEquals(5.0f, m[12], EPSILON);
        assertEquals(10.0f, m[13], EPSILON);
        assertEquals(-20.0f, m[14], EPSILON);
        assertEquals(1.0f, m[15], EPSILON);

        // Basis vectors at yaw 0
        assertEquals(1.0f, m[0], EPSILON);  // X right
        assertEquals(1.0f, m[5], EPSILON);  // Y up
        assertEquals(1.0f, m[10], EPSILON); // Z forward

        // At yaw 90 (East / +X)
        float[] m90 = MatrixMath.modelMatrix(0f, 0f, 0f, 90.0f);
        assertEquals(0.0f, m90[0], EPSILON);
        assertEquals(-1.0f, m90[2], EPSILON);
        assertEquals(1.0f, m90[8], EPSILON);
        assertEquals(0.0f, m90[10], EPSILON);
    }
}

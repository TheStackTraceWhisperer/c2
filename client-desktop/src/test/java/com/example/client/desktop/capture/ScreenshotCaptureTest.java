package com.example.client.desktop.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ScreenshotCaptureTest {

    @TempDir
    Path tempDir;

    private String previousSnapshotsDir;

    @BeforeEach
    void setUp() {
        previousSnapshotsDir = System.getProperty(ScreenshotCapture.PROPERTY_SNAPSHOTS_DIR);
        System.setProperty(ScreenshotCapture.PROPERTY_SNAPSHOTS_DIR, tempDir.toString());
    }

    @AfterEach
    void tearDown() {
        if (previousSnapshotsDir == null) {
            System.clearProperty(ScreenshotCapture.PROPERTY_SNAPSHOTS_DIR);
        } else {
            System.setProperty(ScreenshotCapture.PROPERTY_SNAPSHOTS_DIR, previousSnapshotsDir);
        }
    }

    @Test
    @DisplayName("saveRgbaBuffer decodes OpenGL bottom-up RGBA buffer into correct top-left PNG")
    void testSaveRgbaBuffer() throws Exception {
        int width = 4;
        int height = 4;
        ByteBuffer buffer = BufferUtils.createByteBuffer(width * height * 4);

        // Fill buffer: bottom row (glRow = 0) is RED (255, 0, 0, 255)
        // Top row (glRow = 3) is GREEN (0, 255, 0, 255)
        for (int row = 0; row < height; row++) {
            for (int col = 0; col < width; col++) {
                if (row == 0) {
                    // OpenGL bottom row -> image top row should be inverted or match
                    buffer.put((byte) 255).put((byte) 0).put((byte) 0).put((byte) 255);
                } else if (row == height - 1) {
                    buffer.put((byte) 0).put((byte) 255).put((byte) 0).put((byte) 255);
                } else {
                    buffer.put((byte) 0).put((byte) 0).put((byte) 255).put((byte) 255);
                }
            }
        }
        buffer.flip();

        Path saved = ScreenshotCapture.saveRgbaBuffer(buffer, width, height, "rgba_test.png");
        assertThat(saved.getParent()).isEqualTo(tempDir);
        assertThat(Files.isRegularFile(saved)).isTrue();

        BufferedImage reloaded = ImageIO.read(saved.toFile());
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getWidth()).isEqualTo(4);
        assertThat(reloaded.getHeight()).isEqualTo(4);
        for (int x = 0; x < width; x++) {
            assertThat(reloaded.getRGB(x, 0)).as("glRow=3 GREEN becomes PNG top row y=0").isEqualTo(0xFF00FF00);
            assertThat(reloaded.getRGB(x, 1)).as("glRow=2 BLUE becomes PNG row y=1").isEqualTo(0xFF0000FF);
            assertThat(reloaded.getRGB(x, 2)).as("glRow=1 BLUE becomes PNG row y=2").isEqualTo(0xFF0000FF);
            assertThat(reloaded.getRGB(x, 3)).as("glRow=0 RED becomes PNG bottom row y=3").isEqualTo(0xFFFF0000);
        }
    }
}

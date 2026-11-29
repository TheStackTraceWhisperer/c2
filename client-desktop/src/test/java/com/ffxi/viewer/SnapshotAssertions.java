// package com.ffxi.viewer;
//
// import org.lwjgl.opengl.GL11;
//
// import java.awt.image.BufferedImage;
// import java.io.IOException;
// import java.nio.file.Files;
// import java.nio.file.Path;
// import java.util.ArrayList;
// import java.util.List;
//
// import static org.junit.jupiter.api.Assertions.assertEquals;
// import static org.junit.jupiter.api.Assertions.assertNotNull;
// import static org.junit.jupiter.api.Assertions.assertTrue;
//
// /**
//  * Shared OpenGL and visual image verification assertions for snapshot suites.
//  */
// public final class SnapshotAssertions {
//
//     private SnapshotAssertions() {
//     }
//
//     public static void assertNoGlErrors(String context) {
//         List<String> errors = new ArrayList<>();
//         int err;
//         int guard = 0;
//         while ((err = GL11.glGetError()) != GL11.GL_NO_ERROR && guard++ < 64) {
//             errors.add("0x" + Integer.toHexString(err));
//         }
//         assertTrue(errors.isEmpty(), "OpenGL error(s) in [" + context + "]: " + String.join(", ", errors));
//     }
//
//     public static void assertNonUniformImage(BufferedImage img, String label) {
//         assertNotNull(img, "Snapshot image must not be null for " + label);
//         int width = img.getWidth();
//         int height = img.getHeight();
//         assertTrue(width > 0 && height > 0, "Snapshot dimensions must be positive for " + label);
//
//         int refRgb = img.getRGB(0, 0);
//         int refR = (refRgb >> 16) & 0xFF;
//         int refG = (refRgb >> 8) & 0xFF;
//         int refB = refRgb & 0xFF;
//
//         int stride = Math.max(1, Math.min(8, Math.min(width, height) / 16));
//         long count = 0;
//         long differing = 0;
//         double sumLum = 0.0;
//         double sumLumSq = 0.0;
//
//         for (int y = 0; y < height; y += stride) {
//             for (int x = 0; x < width; x += stride) {
//                 int rgb = img.getRGB(x, y);
//                 int r = (rgb >> 16) & 0xFF;
//                 int g = (rgb >> 8) & 0xFF;
//                 int b = rgb & 0xFF;
//
//                 int maxDiff = Math.max(Math.abs(r - refR), Math.max(Math.abs(g - refG), Math.abs(b - refB)));
//                 if (maxDiff > 12) {
//                     differing++;
//                 }
//
//                 double lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
//                 sumLum += lum;
//                 sumLumSq += lum * lum;
//                 count++;
//             }
//         }
//
//         double mean = sumLum / Math.max(1, count);
//         double variance = Math.max(0.0, (sumLumSq / Math.max(1, count)) - (mean * mean));
//         double stddev = Math.sqrt(variance);
//         double differingFraction = (double) differing / Math.max(1, count);
//
//         assertTrue(
//                 differingFraction >= 0.01 && stddev > 2.0,
//                 String.format("Snapshot '%s' appears blank/uniform (differing=%.3f, lumStddev=%.2f)",
//                         label, differingFraction, stddev)
//         );
//     }
//
//     public static void assertImagesDiffer(BufferedImage a, BufferedImage b, String label) {
//         assertNotNull(a, "First image must not be null for " + label);
//         assertNotNull(b, "Second image must not be null for " + label);
//         assertEquals(a.getWidth(), b.getWidth(), "Image widths must match for " + label);
//         assertEquals(a.getHeight(), b.getHeight(), "Image heights must match for " + label);
//
//         int width = a.getWidth();
//         int height = a.getHeight();
//         int stride = Math.max(1, Math.min(8, Math.min(width, height) / 16));
//
//         long count = 0;
//         long differing = 0;
//         long sumL1 = 0;
//
//         for (int y = 0; y < height; y += stride) {
//             for (int x = 0; x < width; x += stride) {
//                 int rgbA = a.getRGB(x, y);
//                 int rgbB = b.getRGB(x, y);
//                 int dr = Math.abs(((rgbA >> 16) & 0xFF) - ((rgbB >> 16) & 0xFF));
//                 int dg = Math.abs(((rgbA >> 8) & 0xFF) - ((rgbB >> 8) & 0xFF));
//                 int db = Math.abs((rgbA & 0xFF) - (rgbB & 0xFF));
//                 int l1 = dr + dg + db;
//                 sumL1 += l1;
//                 if (l1 > 10) {
//                     differing++;
//                 }
//                 count++;
//             }
//         }
//
//         double meanL1 = (double) sumL1 / Math.max(1, count);
//         double differingFraction = (double) differing / Math.max(1, count);
//         assertTrue(
//                 meanL1 > 1.5 || differingFraction > 0.01,
//                 String.format("Expected images to visually differ for '%s' (meanL1=%.3f, differingFraction=%.4f)",
//                         label, meanL1, differingFraction)
//         );
//     }
//
//     public static void assertValidSnapshotFile(Path path, long minBytes) throws IOException {
//         assertNotNull(path, "Snapshot path must not be null");
//         assertTrue(Files.isRegularFile(path), "Snapshot file must exist: " + path);
//         long size = Files.size(path);
//         assertTrue(size >= minBytes, "Snapshot file too small (" + size + " < " + minBytes + " bytes): " + path);
//     }
// }

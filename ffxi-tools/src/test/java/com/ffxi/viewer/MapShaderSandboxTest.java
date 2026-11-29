// package com.ffxi.viewer;
//
// import com.ffxi.viewer.environment.WeatherPreset;
// import com.ffxi.viewer.shader.NormalMapManager;
// import com.ffxi.viewer.shader.ShadowMapRenderer;
// import org.joml.Matrix4f;
// import org.joml.Vector3f;
// import org.joml.Vector4f;
// import org.junit.jupiter.api.DisplayName;
// import org.junit.jupiter.api.Test;
//
// import java.util.List;
//
// import static org.junit.jupiter.api.Assertions.*;
//
// class MapShaderSandboxTest {
//
//     @Test
//     @DisplayName("Verify all 20 authentic FFXI weather presets have valid 8-slice sky palettes, lighting, and fog")
//     void testWeatherPresetsIntegrity() {
//         assertEquals(20, WeatherPreset.ALL.size(), "Expected exactly 20 canonical FFXI weather presets");
//
//         for (WeatherPreset preset : WeatherPreset.ALL) {
//             assertNotNull(preset.id(), "Weather ID must not be null");
//             assertNotNull(preset.displayName(), "Display name must not be null");
//             assertNotNull(preset.element(), "Elemental affinity must not be null");
//             assertNotNull(preset.effectType(), "Weather effect type must not be null");
//
//             List<WeatherPreset.SkySlice> slices = preset.skySlices();
//             assertEquals(8, slices.size(), "FFXI sky dome must have exactly 8 elevation slices for " + preset.id());
//
//             // Elevations must be ordered from horizon (0.0) to zenith (1.0)
//             assertEquals(0.0f, slices.get(0).elevation(), 0.001f);
//             assertEquals(1.0f, slices.get(7).elevation(), 0.001f);
//             for (int i = 0; i < 7; i++) {
//                 assertTrue(slices.get(i).elevation() <= slices.get(i + 1).elevation(),
//                         "Elevation must increase monotonically from slice " + i + " to " + (i + 1));
//             }
//
//             // Colors must be within valid RGBA range [0, 1]
//             for (WeatherPreset.SkySlice slice : slices) {
//                 assertTrue(slice.color().x >= 0.0f && slice.color().x <= 1.0f);
//                 assertTrue(slice.color().y >= 0.0f && slice.color().y <= 1.0f);
//                 assertTrue(slice.color().z >= 0.0f && slice.color().z <= 1.0f);
//                 assertTrue(slice.color().w >= 0.0f && slice.color().w <= 1.0f);
//             }
//
//             // Fog boundaries must be positive and non-inverted
//             assertTrue(preset.fogNear() >= 0.0f);
//             assertTrue(preset.fogFar() > preset.fogNear());
//         }
//     }
//
//     @Test
//     @DisplayName("Verify smooth weather preset interpolation between Fine and Squall")
//     void testWeatherInterpolation() {
//         WeatherPreset fine = WeatherPreset.FINE;
//         WeatherPreset squall = WeatherPreset.SQUALL;
//
//         WeatherPreset half = WeatherPreset.interpolate(fine, squall, 0.5f);
//         assertEquals(8, half.skySlices().size());
//
//         // Check midpoint interpolation
//         float expectedFogFar = (fine.fogFar() + squall.fogFar()) * 0.5f;
//         assertEquals(expectedFogFar, half.fogFar(), 0.01f);
//
//         float expectedSunX = (fine.sunColor().x + squall.sunColor().x) * 0.5f;
//         assertEquals(expectedSunX, half.sunColor().x, 0.01f);
//     }
//
//     @Test
//     @DisplayName("Verify ShadowMapRenderer.computeLightSpaceMatrix projects target and corners within NDC")
//     void testLightSpaceMatrixComputation() {
//         Vector3f lightDir = new Vector3f(0.5f, -0.8f, 0.2f).normalize();
//         Vector3f target = new Vector3f(100.0f, -15.0f, -50.0f);
//         float boxSize = 1200.0f;
//
//         Matrix4f lightSpaceMatrix = ShadowMapRenderer.computeLightSpaceMatrix(
//                 lightDir, target, boxSize, 10.0f, boxSize * 2.8f, new Matrix4f());
//
//         float[] m = new float[16];
//         lightSpaceMatrix.get(m);
//         for (float val : m) {
//             assertTrue(Float.isFinite(val), "Matrix elements must be finite numbers");
//         }
//
//         Vector4f projectedTarget = new Vector4f(target, 1.0f).mul(lightSpaceMatrix);
//         assertEquals(0.0f, projectedTarget.x, 1e-4f);
//         assertEquals(0.0f, projectedTarget.y, 1e-4f);
//         assertTrue(projectedTarget.z >= -1.0f && projectedTarget.z <= 1.0f);
//
//         Vector4f edgeSample = new Vector4f(target.x + boxSize * 0.5f, target.y, target.z - boxSize * 0.5f, 1.0f)
//                 .mul(lightSpaceMatrix);
//         assertTrue(Math.abs(edgeSample.x) <= 1.0f && Math.abs(edgeSample.y) <= 1.0f);
//
//         // Near-vertical fallback when |normLight.y| > 0.98f must remain non-degenerate
//         Matrix4f verticalMatrix = ShadowMapRenderer.computeLightSpaceMatrix(
//                 new Vector3f(0.0f, -1.0f, 0.0f), target, boxSize, 10.0f, boxSize * 2.8f, new Matrix4f());
//         Vector4f verticalTarget = new Vector4f(target, 1.0f).mul(verticalMatrix);
//         assertTrue(Float.isFinite(verticalTarget.x) && Float.isFinite(verticalTarget.y) && Float.isFinite(verticalTarget.z));
//         assertEquals(0.0f, verticalTarget.x, 1e-4f);
//         assertEquals(0.0f, verticalTarget.y, 1e-4f);
//     }
//
//     @Test
//     @DisplayName("Verify NormalMapManager produces flat normals for uniform input and non-trivial slopes for gradients")
//     void testSobelNormalMapMath() {
//         int w = 4;
//         int h = 4;
//         byte[] flatRgba = new byte[w * h * 4];
//         for (int i = 0; i < w * h * 4; i += 4) {
//             flatRgba[i] = (byte) 128;
//             flatRgba[i + 1] = (byte) 128;
//             flatRgba[i + 2] = (byte) 128;
//             flatRgba[i + 3] = (byte) 255;
//         }
//
//         byte[] rgb = NormalMapManager.computeNormalMapRgbBytes(flatRgba, w, h, 1.0f);
//         assertEquals(w * h * 3, rgb.length);
//         for (int i = 0; i < rgb.length; i += 3) {
//             assertEquals(128, rgb[i] & 0xFF);
//             assertEquals(128, rgb[i + 1] & 0xFF);
//             assertEquals(255, rgb[i + 2] & 0xFF);
//         }
//
//         // Sloped ramp (intensity increases left-to-right and top-to-bottom) must produce tilted X/Y normal components
//         byte[] slopedRgba = new byte[w * h * 4];
//         for (int y = 0; y < h; y++) {
//             for (int x = 0; x < w; x++) {
//                 int v = Math.min(255, x * 64 + y * 32);
//                 int idx = (y * w + x) * 4;
//                 slopedRgba[idx] = (byte) v;
//                 slopedRgba[idx + 1] = (byte) v;
//                 slopedRgba[idx + 2] = (byte) v;
//                 slopedRgba[idx + 3] = (byte) 255;
//             }
//         }
//         byte[] slopedNormals = NormalMapManager.computeNormalMapRgbBytes(slopedRgba, w, h, 2.0f);
//         int centerOffset = ((1 * w) + 1) * 3;
//         int nxByte = slopedNormals[centerOffset] & 0xFF;
//         int nyByte = slopedNormals[centerOffset + 1] & 0xFF;
//         int nzByte = slopedNormals[centerOffset + 2] & 0xFF;
//         assertNotEquals(128, nxByte, "Horizontal height gradient should produce non-neutral normal X");
//         assertNotEquals(128, nyByte, "Vertical height gradient should produce non-neutral normal Y");
//         assertTrue(nzByte > 128 && nzByte < 255, "Normal Z should tilt away from +1.0 on sloped surface");
//     }
// }

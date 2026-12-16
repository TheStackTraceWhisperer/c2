package catalyst.client.engine.environment;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Random;

/**
 * Authentic FFXI atmospheric weather particle system and elemental environment simulator.
 * Simulates camera-anchored weather particles (rain streaks, heavy rain squalls, snow crystals,
 * blizzard drifts, and sandstorm dust billboards) and manages dynamic lightning bolt flash cycles.
 */
public final class WeatherParticleSystem implements AutoCloseable {

    public static final int MAX_PARTICLES = 3000;
    private static final float EMITTER_RADIUS = 35.0f;
    private static final float EMITTER_HEIGHT = 25.0f;

    private final float[] posX = new float[MAX_PARTICLES];
    private final float[] posY = new float[MAX_PARTICLES];
    private final float[] posZ = new float[MAX_PARTICLES];
    private final float[] velX = new float[MAX_PARTICLES];
    private final float[] velY = new float[MAX_PARTICLES];
    private final float[] velZ = new float[MAX_PARTICLES];
    private final float[] length = new float[MAX_PARTICLES];
    private final float[] life = new float[MAX_PARTICLES];

    private final Random random = new Random(1337);
    private final WeatherStreakRenderer streakRenderer;

    private float lightningTimer = 4.0f;
    private float lightningFlashDuration = 0.0f;
    private float lightningIntensity = 0.0f;
    private boolean lightningActive = false;

    public WeatherParticleSystem() {
        this.streakRenderer = new WeatherStreakRenderer(MAX_PARTICLES);
        for (int i = 0; i < MAX_PARTICLES; i++) {
            resetParticle(i, new Vector3f(0f, 0f, 0f), WeatherPreset.WeatherEffectType.RAIN, new Vector3f(0f, 10f, 0f));
            life[i] = random.nextFloat();
        }
    }

    private void resetParticle(int i, Vector3f origin, WeatherPreset.WeatherEffectType type, Vector3f wind) {
        float angle = random.nextFloat() * (float) (2.0 * Math.PI);
        float dist = (float) Math.sqrt(random.nextFloat()) * EMITTER_RADIUS;

        posX[i] = origin.x + (float) Math.cos(angle) * dist;
        posY[i] = origin.y - random.nextFloat() * EMITTER_HEIGHT;
        posZ[i] = origin.z + (float) Math.sin(angle) * dist;

        switch (type) {
            case RAIN -> {
                velX[i] = wind.x + (random.nextFloat() - 0.5f) * 1.5f;
                velY[i] = 22.0f + random.nextFloat() * 6.0f;
                velZ[i] = wind.z + (random.nextFloat() - 0.5f) * 1.5f;
                length[i] = 0.9f + random.nextFloat() * 0.5f;
            }
            case HEAVY_RAIN, THUNDERSTORM -> {
                velX[i] = wind.x * 1.4f + (random.nextFloat() - 0.5f) * 2.5f;
                velY[i] = 32.0f + random.nextFloat() * 10.0f;
                velZ[i] = wind.z * 1.4f + (random.nextFloat() - 0.5f) * 2.5f;
                length[i] = 1.4f + random.nextFloat() * 0.8f;
            }
            case SNOW -> {
                velX[i] = wind.x * 0.4f + (random.nextFloat() - 0.5f) * 2.0f;
                velY[i] = 2.8f + random.nextFloat() * 1.5f;
                velZ[i] = wind.z * 0.4f + (random.nextFloat() - 0.5f) * 2.0f;
                length[i] = 0.12f + random.nextFloat() * 0.10f;
            }
            case BLIZZARD -> {
                velX[i] = wind.x * 1.2f + (random.nextFloat() - 0.5f) * 4.0f;
                velY[i] = 5.5f + random.nextFloat() * 3.0f;
                velZ[i] = wind.z * 1.2f + (random.nextFloat() - 0.5f) * 4.0f;
                length[i] = 0.25f + random.nextFloat() * 0.20f;
            }
            case SANDSTORM, DUST_STORM -> {
                velX[i] = wind.x * 1.5f + (random.nextFloat() - 0.5f) * 3.0f;
                velY[i] = (0.4f - random.nextFloat()) * 3.5f;
                velZ[i] = wind.z * 1.5f + (random.nextFloat() - 0.5f) * 3.0f;
                length[i] = 0.35f + random.nextFloat() * 0.35f;
            }
            default -> {
                velX[i] = 0f; velY[i] = 0f; velZ[i] = 0f;
                length[i] = 0f;
            }
        }
        life[i] = 1.0f;
    }

    /**
     * Updates physics and life cycles for all active weather particles and advances lightning timers.
     */
    public void update(float dt, Vector3f cameraPos, WeatherPreset preset) {
        if (preset == null) {
            return;
        }
        WeatherPreset.WeatherEffectType effect = preset.effectType();
        updateLightning(dt, effect);
        int activeCount = getActiveParticleCount(effect);
        if (activeCount == 0) {
            return;
        }
        Vector3f wind = preset.windVector();
        for (int i = 0; i < activeCount; i++) {
            posX[i] += velX[i] * dt;
            posY[i] += velY[i] * dt;
            posZ[i] += velZ[i] * dt;
            float dx = posX[i] - cameraPos.x;
            float dy = posY[i] - cameraPos.y;
            float dz = posZ[i] - cameraPos.z;
            if (dy > 5.0f || dy < -(EMITTER_HEIGHT + 5.0f) || (dx * dx + dz * dz) > EMITTER_RADIUS * EMITTER_RADIUS) {
                resetParticle(i, cameraPos, effect, wind);
            }
        }
    }

    private void updateLightning(float dt, WeatherPreset.WeatherEffectType effect) {
        if (effect != WeatherPreset.WeatherEffectType.THUNDERSTORM) {
            lightningActive = false;
            lightningIntensity = 0.0f;
            return;
        }
        lightningTimer -= dt;
        if (lightningTimer <= 0.0f && !lightningActive) {
            lightningActive = true;
            lightningFlashDuration = 0.22f + random.nextFloat() * 0.15f;
            lightningTimer = 3.5f + random.nextFloat() * 6.0f;
        }
        if (!lightningActive) {
            lightningIntensity = 0.0f;
            return;
        }
        lightningFlashDuration -= dt;
        if (lightningFlashDuration <= 0.0f) {
            lightningActive = false;
            lightningIntensity = 0.0f;
        } else {
            lightningIntensity = (float) Math.max(0.0, Math.sin(lightningFlashDuration * 25.0f)) * 2.2f;
        }
    }

    private int getActiveParticleCount(WeatherPreset.WeatherEffectType effect) {
        return switch (effect) {
            case RAIN -> 1200;
            case HEAVY_RAIN, THUNDERSTORM -> 2600;
            case SNOW -> 800;
            case BLIZZARD -> 2200;
            case SANDSTORM -> 1800;
            case DUST_STORM -> 900;
            default -> 0;
        };
    }

    /**
     * Renders active weather streaks/particles.
     */
    public void render(Matrix4f projMatrix, Matrix4f viewMatrix, WeatherPreset preset) {
        if (preset == null) {
            return;
        }
        WeatherPreset.WeatherEffectType effect = preset.effectType();
        int activeCount = getActiveParticleCount(effect);
        if (activeCount == 0) {
            return;
        }
        streakRenderer.render(projMatrix, viewMatrix, effect, activeCount, posX, posY, posZ, velX, velY, velZ, length);
    }

    public float getLightningIntensity() {
        return lightningIntensity;
    }

    public boolean isLightningActive() {
        return lightningActive;
    }

    @Override
    public void close() {
        streakRenderer.close();
    }
}

package catalyst.client.engine.environment;

import catalyst.dat.model.ZoneEnvironmentResource;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Package-private math and diurnal interpolation helpers for {@link ZoneEnvironmentTable}.
 */
final class ZoneEnvironmentInterpolator {

    static final float MINUTES_PER_DAY = 24.0f * 60.0f;
    private static final float RETAIL_TWO_PI = (float) (2.0 * Math.PI);
    private static final float RETAIL_PI = (float) Math.PI;

    private ZoneEnvironmentInterpolator() {
    }

    static ZoneEnvironmentResource lerpEnvironment(
            ZoneEnvironmentResource prev,
            ZoneEnvironmentResource next,
            float t
    ) {
        if (t <= 0.0f || prev.equals(next)) {
            return prev;
        }
        if (t >= 1.0f) {
            return next;
        }
        boolean indoor = prev.isIndoor() || next.isIndoor();
        ZoneEnvironmentResource.LightGroup actor = lerpLightGroup(prev.actorGroup(), next.actorGroup(), t, indoor);
        ZoneEnvironmentResource.LightGroup bg = lerpLightGroup(prev.bgGroup(), next.bgGroup(), t, indoor);

        int[] prevSky = prev.skyRgba();
        int[] nextSky = next.skyRgba();
        int[] skyRgba = new int[ZoneEnvironmentResource.SKY_SLICE_COUNT * 4];
        for (int k = 0; k < skyRgba.length; k++) {
            skyRgba[k] = lerpByte(prevSky[k], nextSky[k], t);
        }

        float[] prevStops = prev.skyStops();
        float[] nextStops = next.skyStops();
        float[] skyStops = new float[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        for (int k = 0; k < skyStops.length; k++) {
            skyStops[k] = prevStops[k] + (nextStops[k] - prevStops[k]) * t;
        }

        return new ZoneEnvironmentResource(
                prev.sectionId(), prev.sectionType(), prev.sectionStart(), prev.sectionSize(),
                prev.flags() | next.flags(),
                actor, bg,
                lerpByte(prev.clearR(), next.clearR(), t),
                lerpByte(prev.clearG(), next.clearG(), t),
                lerpByte(prev.clearB(), next.clearB(), t),
                lerpByte(prev.clearA(), next.clearA(), t),
                prev.drawDist() + (next.drawDist() - prev.drawDist()) * t,
                prev.hasDome(),
                prev.spokeCount(),
                prev.skyRadius() + (next.skyRadius() - prev.skyRadius()) * t,
                skyRgba,
                skyStops
        );
    }

    private static ZoneEnvironmentResource.LightGroup lerpLightGroup(
            ZoneEnvironmentResource.LightGroup a,
            ZoneEnvironmentResource.LightGroup b,
            float t,
            boolean indoor
    ) {
        int moonR = lerpByte(a.moonR(), b.moonR(), t);
        int moonG = lerpByte(a.moonG(), b.moonG(), t);
        int moonB = lerpByte(a.moonB(), b.moonB(), t);
        int moonA = lerpByte(a.moonA(), b.moonA(), t);
        if (indoor) {
            int[] turned = turnSignedDirection(
                    a.moonR(), a.moonG(), a.moonB(), b.moonR(), b.moonG(), b.moonB(), t);
            moonR = turned[0];
            moonG = turned[1];
            moonB = turned[2];
        }
        return new ZoneEnvironmentResource.LightGroup(
                lerpByte(a.sunR(), b.sunR(), t), lerpByte(a.sunG(), b.sunG(), t),
                lerpByte(a.sunB(), b.sunB(), t), lerpByte(a.sunA(), b.sunA(), t),
                moonR, moonG, moonB, moonA,
                lerpByte(a.ambientR(), b.ambientR(), t), lerpByte(a.ambientG(), b.ambientG(), t),
                lerpByte(a.ambientB(), b.ambientB(), t), lerpByte(a.ambientA(), b.ambientA(), t),
                lerpByte(a.fogR(), b.fogR(), t), lerpByte(a.fogG(), b.fogG(), t),
                lerpByte(a.fogB(), b.fogB(), t), lerpByte(a.fogA(), b.fogA(), t),
                a.fogEnd() + (b.fogEnd() - a.fogEnd()) * t,
                a.fogStart() + (b.fogStart() - a.fogStart()) * t,
                a.lightScale() + (b.lightScale() - a.lightScale()) * t
        );
    }

    private static int lerpByte(int a, int b, float t) {
        return Math.max(0, Math.min(255, a + (int) ((b - a) * t)));
    }

    private static int[] turnSignedDirection(
            int ar, int ag, int ab,
            int br, int bg, int bb,
            float t
    ) {
        Vector3f p = new Vector3f((byte) ar, (byte) ag, (byte) ab);
        Vector3f n = new Vector3f((byte) br, (byte) bg, (byte) bb);
        if (p.lengthSquared() < 1e-6f || n.lengthSquared() < 1e-6f) {
            return new int[]{ar, ag, ab};
        }
        p.normalize();
        n.normalize();
        Vector3f axis = new Vector3f(p).cross(n);
        Vector3f rotated = new Vector3f(p);
        if (axis.lengthSquared() > 1e-8f) {
            axis.normalize();
            float angle = (float) Math.acos(Math.max(-1.0f, Math.min(1.0f, p.dot(n)))) * t;
            new Quaternionf(new AxisAngle4f(angle, axis)).transform(rotated);
        }
        return new int[]{
                ((int) (rotated.x * 127.0f)) & 0xFF,
                ((int) (rotated.y * 127.0f)) & 0xFF,
                ((int) (rotated.z * 127.0f)) & 0xFF
        };
    }

    static Vector3f[] computeSunMoonTravelDirections(float minuteOfDay) {
        float a = (positiveMod(minuteOfDay, MINUTES_PER_DAY) / MINUTES_PER_DAY) * RETAIL_TWO_PI;
        Vector3f moon = new Vector3f((float) Math.sin(a), (float) Math.cos(a), 0.0f);
        float b = a + RETAIL_PI;
        if (b > RETAIL_PI) {
            b -= RETAIL_TWO_PI;
        }
        if (b < -RETAIL_PI) {
            b += RETAIL_TWO_PI;
        }
        return new Vector3f[]{new Vector3f((float) Math.sin(b), (float) Math.cos(b), 0.0f), moon};
    }

    static float computeDayBlend(float minuteOfDay) {
        if (minuteOfDay < 355.0f || minuteOfDay >= 1085.0f) {
            return 0.0f;
        }
        if (minuteOfDay < 365.0f) {
            return (minuteOfDay - 355.0f) / 10.0f;
        }
        if (minuteOfDay < 1075.0f) {
            return 1.0f;
        }
        return (1085.0f - minuteOfDay) / 10.0f;
    }

    static Vector3f rgb(int r, int g, int b) {
        return new Vector3f(r / 255.0f, g / 255.0f, b / 255.0f);
    }

    static Vector3f decodeSignedDir(int r, int g, int b) {
        Vector3f dir = new Vector3f((byte) r, (byte) g, (byte) b);
        if (dir.lengthSquared() < 1e-6f) {
            return new Vector3f(0.0f, 1.0f, 0.0f);
        }
        return dir.normalize();
    }

    static float positiveMod(float value, float modulus) {
        float r = value % modulus;
        return r < 0.0f ? r + modulus : r;
    }

    static int findPrevKeyIndex(int[] sortedMinutes, float now) {
        int i = -1;
        for (int idx = sortedMinutes.length - 1; idx >= 0; idx--) {
            if (sortedMinutes[idx] <= now) {
                i = idx;
                break;
            }
        }
        if (i < 0) {
            i = sortedMinutes.length - 1;
        }
        int targetMinute = sortedMinutes[i];
        for (int idx = 0; idx <= i; idx++) {
            if (sortedMinutes[idx] == targetMinute) {
                return idx;
            }
        }
        return i;
    }

    static int findNextKeyIndex(int[] sortedMinutes, float now) {
        for (int idx = 0; idx < sortedMinutes.length; idx++) {
            if (sortedMinutes[idx] > now) {
                return idx;
            }
        }
        return 0;
    }

    static Vector3f[] resolveLightingVectors(
            boolean indoor,
            float minuteOfDay,
            Vector3f sunTravel,
            Vector3f moonTravel,
            ZoneEnvironmentResource.LightGroup bg,
            ZoneEnvironmentResource.LightGroup actor
    ) {
        Vector3f bgSunColor = rgb(bg.sunR(), bg.sunG(), bg.sunB()).mul(bg.lightScale());
        Vector3f bgMoonColor = rgb(bg.moonR(), bg.moonG(), bg.moonB()).mul(bg.lightScale());
        Vector3f actorSunColor = rgb(actor.sunR(), actor.sunG(), actor.sunB()).mul(actor.lightScale());
        Vector3f actorMoonColor = rgb(actor.moonR(), actor.moonG(), actor.moonB()).mul(actor.lightScale());
        if (indoor) {
            return new Vector3f[]{
                    new Vector3f(decodeSignedDir(bg.moonR(), bg.moonG(), bg.moonB())).negate(),
                    new Vector3f(bgSunColor),
                    new Vector3f(0.0f, -1.0f, 0.0f),
                    new Vector3f(0.0f),
                    new Vector3f(decodeSignedDir(actor.moonR(), actor.moonG(), actor.moonB())).negate(),
                    new Vector3f(actorSunColor)
            };
        }
        Vector3f sunToward = new Vector3f(sunTravel).negate();
        Vector3f moonToward = new Vector3f(moonTravel).negate();
        float dayBlend = computeDayBlend(minuteOfDay);
        return new Vector3f[]{
                sunToward, bgSunColor, moonToward, bgMoonColor,
                (sunTravel.y >= 0.0f) ? new Vector3f(sunToward) : new Vector3f(moonToward),
                new Vector3f(actorMoonColor).lerp(actorSunColor, dayBlend)
        };
    }
}

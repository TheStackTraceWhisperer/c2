package catalyst.client.engine.environment;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ZoneEnvironmentResource;
import catalyst.client.engine.environment.ZoneEnvironmentDirectoryScanner.ScannedKey;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Retail {@code S2F_Environment} ({@code 0x2F}) lookup and diurnal interpolation table built from a
 * zone DAT's {@code weat/<tag>/<HHMM>} and area override ({@code <area>/<tag>/<HHMM>}) hierarchy.
 */
public final class ZoneEnvironmentTable {

    public record TimedEnvironmentKey(int minuteOfDay, ZoneEnvironmentResource resource) {
    }

    public record ResolvedEnvironment(
            boolean indoor,
            float minuteOfDay,
            String weatherTag,
            Vector3f sunTravelDir,
            Vector3f moonTravelDir,
            Vector3f bgLight0Dir,
            Vector3f bgLight0Color,
            Vector3f bgLight1Dir,
            Vector3f bgLight1Color,
            Vector3f bgAmbientColor,
            Vector3f actorLightDir,
            Vector3f actorLightColor,
            Vector3f actorAmbientColor,
            Vector3f fogColor,
            float fogStart,
            float fogEnd,
            Vector3f clearColor,
            float drawDist,
            boolean hasDome,
            int spokeCount,
            float skyRadius,
            Vector3f[] skyColors,
            float[] skyStops
    ) {
    }

    private record TagKeys(String tag, List<TimedEnvironmentKey> keys) {
    }

    private final Map<String, List<TimedEnvironmentKey>> zoneKeys;
    private final Map<String, Map<String, List<TimedEnvironmentKey>>> areaKeys;

    private ZoneEnvironmentTable(
            Map<String, List<TimedEnvironmentKey>> zoneKeys,
            Map<String, Map<String, List<TimedEnvironmentKey>>> areaKeys
    ) {
        this.zoneKeys = zoneKeys;
        this.areaKeys = areaKeys;
    }

    public static ZoneEnvironmentTable fromDirectory(DirectoryResource root) {
        ZoneEnvironmentDirectoryScanner.ScanResult scan = ZoneEnvironmentDirectoryScanner.scan(root);
        Map<String, List<TimedEnvironmentKey>> zone = toPublicKeyMap(scan.zoneKeys());
        Map<String, Map<String, List<TimedEnvironmentKey>>> areas = new HashMap<>();
        for (var e : scan.areaKeys().entrySet()) {
            areas.put(e.getKey(), toPublicKeyMap(e.getValue()));
        }
        return new ZoneEnvironmentTable(Collections.unmodifiableMap(zone), Collections.unmodifiableMap(areas));
    }

    private static Map<String, List<TimedEnvironmentKey>> toPublicKeyMap(Map<String, List<ScannedKey>> raw) {
        Map<String, List<TimedEnvironmentKey>> out = new HashMap<>(raw.size());
        for (var e : raw.entrySet()) {
            List<TimedEnvironmentKey> list = new ArrayList<>(e.getValue().size());
            for (ScannedKey sk : e.getValue()) {
                list.add(new TimedEnvironmentKey(sk.minuteOfDay(), sk.resource()));
            }
            out.put(e.getKey(), Collections.unmodifiableList(list));
        }
        return Collections.unmodifiableMap(out);
    }

    public boolean isEmpty() {
        return zoneKeys.isEmpty() && areaKeys.isEmpty();
    }

    public Set<String> availableWeatherTags() {
        return Collections.unmodifiableSet(zoneKeys.keySet());
    }

    public Set<String> availableAreaIds() {
        return Collections.unmodifiableSet(areaKeys.keySet());
    }

    public Optional<ResolvedEnvironment> resolve(String weatherTag, float minuteOfDay, String areaId) {
        String normWeather = ZoneEnvironmentDirectoryScanner.sanitizeId(weatherTag);
        String normArea = ZoneEnvironmentDirectoryScanner.sanitizeId(areaId);
        if (!normArea.isEmpty()) {
            Map<String, List<TimedEnvironmentKey>> areaMap = areaKeys.get(normArea);
            Optional<ResolvedEnvironment> resolvedArea = resolveFromMap(areaMap, normWeather, minuteOfDay);
            if (resolvedArea.isPresent()) {
                return resolvedArea;
            }
        }
        return resolveFromMap(zoneKeys, normWeather, minuteOfDay);
    }

    private static Optional<ResolvedEnvironment> resolveFromMap(
            Map<String, List<TimedEnvironmentKey>> map,
            String weatherTag,
            float minuteOfDay
    ) {
        TagKeys selected = selectWeatherKeys(map, weatherTag);
        if (selected == null) {
            return Optional.empty();
        }
        List<TimedEnvironmentKey> keys = selected.keys();
        float now = ZoneEnvironmentInterpolator.positiveMod(minuteOfDay, ZoneEnvironmentInterpolator.MINUTES_PER_DAY);
        int[] minutes = keys.stream().mapToInt(TimedEnvironmentKey::minuteOfDay).toArray();
        int i = ZoneEnvironmentInterpolator.findPrevKeyIndex(minutes, now);
        int j = ZoneEnvironmentInterpolator.findNextKeyIndex(minutes, now);

        float p = minutes[i];
        float n = minutes[j];
        float span = ZoneEnvironmentInterpolator.positiveMod(n - p, ZoneEnvironmentInterpolator.MINUTES_PER_DAY);
        float into = ZoneEnvironmentInterpolator.positiveMod(now - p, ZoneEnvironmentInterpolator.MINUTES_PER_DAY);
        float t = (span == 0.0f) ? 0.0f : (into / span);

        ZoneEnvironmentResource interpolated =
                ZoneEnvironmentInterpolator.lerpEnvironment(keys.get(i).resource(), keys.get(j).resource(), t);
        return Optional.of(toResolvedEnvironment(interpolated, selected.tag(), now));
    }

    private static TagKeys selectWeatherKeys(Map<String, List<TimedEnvironmentKey>> map, String weatherTag) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        for (String candidate : new String[]{weatherTag, "suny", "fine"}) {
            if (candidate != null && !candidate.isEmpty()) {
                List<TimedEnvironmentKey> list = map.get(candidate);
                if (list != null && !list.isEmpty()) {
                    return new TagKeys(candidate, list);
                }
            }
        }
        var first = map.entrySet().iterator().next();
        return first.getValue().isEmpty() ? null : new TagKeys(first.getKey(), first.getValue());
    }

    private static ResolvedEnvironment toResolvedEnvironment(
            ZoneEnvironmentResource env,
            String weatherTag,
            float minuteOfDay
    ) {
        Vector3f[] sunMoon = computeSunMoonTravelDirections(minuteOfDay);
        ZoneEnvironmentResource.LightGroup bg = env.bgGroup();
        ZoneEnvironmentResource.LightGroup actor = env.actorGroup();
        boolean indoor = env.isIndoor();
        Vector3f[] dirsAndColors = ZoneEnvironmentInterpolator.resolveLightingVectors(
                indoor, minuteOfDay, sunMoon[0], sunMoon[1], bg, actor);

        float fogStart = bg.fogStart();
        float fogEnd = Math.max(fogStart + 1.0f, bg.fogEnd());
        Vector3f[] skyColors = new Vector3f[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        float[] skyStops = new float[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        for (int k = 0; k < ZoneEnvironmentResource.SKY_SLICE_COUNT; k++) {
            skyColors[k] = ZoneEnvironmentInterpolator.rgb(env.skyR(k), env.skyG(k), env.skyB(k));
            skyStops[k] = env.skyStop(k);
        }

        return new ResolvedEnvironment(
                indoor, minuteOfDay, weatherTag, sunMoon[0], sunMoon[1],
                dirsAndColors[0], dirsAndColors[1], dirsAndColors[2], dirsAndColors[3],
                ZoneEnvironmentInterpolator.rgb(bg.ambientR(), bg.ambientG(), bg.ambientB()),
                dirsAndColors[4], dirsAndColors[5],
                ZoneEnvironmentInterpolator.rgb(actor.ambientR(), actor.ambientG(), actor.ambientB()),
                ZoneEnvironmentInterpolator.rgb(bg.fogR(), bg.fogG(), bg.fogB()),
                fogStart, fogEnd,
                ZoneEnvironmentInterpolator.rgb(env.clearR(), env.clearG(), env.clearB()),
                env.drawDist(), env.hasDome(), Math.max(8, env.spokeCount()),
                env.skyRadius() > 0.0f ? env.skyRadius() : 1200.0f,
                skyColors, skyStops
        );
    }

    public static Vector3f[] computeSunMoonTravelDirections(float minuteOfDay) {
        return ZoneEnvironmentInterpolator.computeSunMoonTravelDirections(minuteOfDay);
    }

    public static ResolvedEnvironment fromFallbackPreset(WeatherPreset preset, float minuteOfDay) {
        WeatherPreset effective = preset != null ? preset : WeatherPreset.FINE;
        float now = ZoneEnvironmentInterpolator.positiveMod(minuteOfDay, ZoneEnvironmentInterpolator.MINUTES_PER_DAY);
        Vector3f[] sunMoon = computeSunMoonTravelDirections(now);
        Vector3f sunTravel = sunMoon[0];
        Vector3f moonTravel = sunMoon[1];
        boolean night = sunTravel.y < 0.0f;

        Vector3f sunColor = new Vector3f(effective.sunColor()).mul(effective.diffuseMultiplier());
        Vector3f moonColor = new Vector3f(effective.moonColor()).mul(effective.diffuseMultiplier());
        Vector3f ambient = new Vector3f(effective.ambientColor()).mul(night ? 0.5f : 1.0f);

        Vector3f[] skyColors = new Vector3f[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        float[] skyStops = new float[ZoneEnvironmentResource.SKY_SLICE_COUNT];
        for (int i = 0; i < ZoneEnvironmentResource.SKY_SLICE_COUNT; i++) {
            WeatherPreset.SkySlice slice = effective.skySlices().get(Math.min(i, effective.skySlices().size() - 1));
            skyColors[i] = new Vector3f(slice.color().x, slice.color().y, slice.color().z).mul(night ? 0.35f : 1.0f);
            skyStops[i] = slice.elevation();
        }

        return new ResolvedEnvironment(
                false, now, effective.id(), sunTravel, moonTravel,
                new Vector3f(sunTravel).negate(), sunColor,
                new Vector3f(moonTravel).negate(), moonColor,
                ambient,
                night ? new Vector3f(moonTravel).negate() : new Vector3f(sunTravel).negate(),
                night ? moonColor : sunColor,
                ambient,
                new Vector3f(effective.fogColor()), effective.fogNear(), effective.fogFar(),
                new Vector3f(effective.clearColor().x, effective.clearColor().y, effective.clearColor().z),
                600.0f, true, 24, 1200.0f, skyColors, skyStops
        );
    }
}

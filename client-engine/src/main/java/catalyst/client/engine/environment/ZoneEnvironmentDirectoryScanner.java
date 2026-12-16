package catalyst.client.engine.environment;

import catalyst.dat.model.DirectoryResource;
import catalyst.dat.model.ResourceNode;
import catalyst.dat.model.ZoneEnvironmentResource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Package-private DAT directory scanner that extracts sorted {@code weat/<tag>/<HHMM>}
 * and area-override environment keyframes for {@link ZoneEnvironmentTable}.
 */
final class ZoneEnvironmentDirectoryScanner {

    private static final Set<String> WEATHER_TAGS = Set.of(
            "fine", "suny", "clod", "mist", "dryw", "heat", "rain", "squl", "dust", "sand",
            "wind", "stom", "snow", "bliz", "thdr", "bolt", "aura", "ligt", "fogd", "dark"
    );

    record ScannedKey(int minuteOfDay, ZoneEnvironmentResource resource) {
    }

    record ScanResult(
            Map<String, List<ScannedKey>> zoneKeys,
            Map<String, Map<String, List<ScannedKey>>> areaKeys
    ) {
    }

    private ZoneEnvironmentDirectoryScanner() {
    }

    static ScanResult scan(DirectoryResource root) {
        Map<String, List<ScannedKey>> rawZone = new HashMap<>();
        Map<String, Map<String, List<ScannedKey>>> rawAreas = new HashMap<>();
        if (root != null) {
            collectRecursive(root, true, new ArrayList<>(), rawZone, rawAreas);
        }
        Map<String, List<ScannedKey>> sortedZone = sortKeysMap(rawZone);
        Map<String, Map<String, List<ScannedKey>>> sortedAreas = new HashMap<>();
        for (var entry : rawAreas.entrySet()) {
            sortedAreas.put(entry.getKey(), sortKeysMap(entry.getValue()));
        }
        return new ScanResult(Collections.unmodifiableMap(sortedZone), Collections.unmodifiableMap(sortedAreas));
    }

    static String sanitizeId(String id) {
        if (id == null) {
            return "";
        }
        int nul = id.indexOf('\0');
        String trimmed = (nul >= 0 ? id.substring(0, nul) : id).trim();
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static void collectRecursive(
            DirectoryResource dir,
            boolean isRootWrapper,
            List<String> stack,
            Map<String, List<ScannedKey>> rawZone,
            Map<String, Map<String, List<ScannedKey>>> rawAreas
    ) {
        String id = sanitizeId(dir.sectionId());
        boolean pushed = !isRootWrapper && !"__root__".equals(id) && !id.isEmpty();
        if (pushed) {
            stack.add(id);
        }
        for (ResourceNode child : dir.children()) {
            if (child instanceof DirectoryResource subDir) {
                collectRecursive(subDir, false, stack, rawZone, rawAreas);
            } else if (child instanceof ZoneEnvironmentResource env) {
                recordEnvironmentNode(stack, env, rawZone, rawAreas);
            }
        }
        if (pushed) {
            stack.remove(stack.size() - 1);
        }
    }

    private static void recordEnvironmentNode(
            List<String> stack,
            ZoneEnvironmentResource env,
            Map<String, List<ScannedKey>> rawZone,
            Map<String, Map<String, List<ScannedKey>>> rawAreas
    ) {
        Integer minute = parseHhMmMinutes(sanitizeId(env.sectionId()));
        if (minute == null) {
            return;
        }
        int n = stack.size();
        if (n == 4 && "weat".equals(stack.get(2)) && !"weat".equals(stack.get(1))) {
            addAreaKey(rawAreas, stack.get(1), stack.get(3), minute, env);
        } else if (n >= 2 && "weat".equals(stack.get(n - 2))) {
            rawZone.computeIfAbsent(stack.get(n - 1), ignored -> new ArrayList<>())
                    .add(new ScannedKey(minute, env));
        } else if (n == 3 && !"weat".equals(stack.get(1)) && WEATHER_TAGS.contains(stack.get(2))) {
            addAreaKey(rawAreas, stack.get(1), stack.get(2), minute, env);
        }
    }

    private static void addAreaKey(
            Map<String, Map<String, List<ScannedKey>>> rawAreas,
            String areaId,
            String tag,
            int minute,
            ZoneEnvironmentResource env
    ) {
        rawAreas.computeIfAbsent(areaId, ignored -> new HashMap<>())
                .computeIfAbsent(tag, ignored -> new ArrayList<>())
                .add(new ScannedKey(minute, env));
    }

    private static Map<String, List<ScannedKey>> sortKeysMap(Map<String, List<ScannedKey>> raw) {
        Map<String, List<ScannedKey>> out = new HashMap<>(raw.size());
        for (var entry : raw.entrySet()) {
            List<ScannedKey> list = new ArrayList<>(entry.getValue());
            list.sort(Comparator.comparingInt(ScannedKey::minuteOfDay));
            out.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        return out;
    }

    private static Integer parseHhMmMinutes(String id) {
        if (id == null || id.length() != 4) {
            return null;
        }
        for (int i = 0; i < 4; i++) {
            char c = id.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        int hh = (id.charAt(0) - '0') * 10 + (id.charAt(1) - '0');
        int mm = (id.charAt(2) - '0') * 10 + (id.charAt(3) - '0');
        return (hh <= 24 && mm < 60) ? (hh * 60 + mm) : null;
    }
}

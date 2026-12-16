package catalyst.client.engine.character;

import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.tables.RaceGenderConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Package-private thread-safe LRU store for decoded CPU character payloads and race emote caches.
 * Parameterized by key type {@code K} so no dependency back to {@link CharacterAssetCache} exists.
 */
final class CharacterCpuAssetStore<K> {

    @FunctionalInterface
    interface Loader<K> {
        LoadedCharacter load(K key) throws IOException;
    }

    private record RaceEmoteKey(Path normalizedRoot, RaceGenderConfig race) {
    }

    private final int maxEntries;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<K, LoadedCharacter> cpuCache = new LinkedHashMap<>(64, 0.75f, true);
    private final ConcurrentHashMap<RaceEmoteKey, List<SkeletonAnimationResource>> raceEmoteCache =
            new ConcurrentHashMap<>();

    CharacterCpuAssetStore(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    int size() {
        lock.lock();
        try {
            return cpuCache.size();
        } finally {
            lock.unlock();
        }
    }

    LoadedCharacter getOrLoad(K key, Loader<K> loader) throws IOException {
        lock.lock();
        try {
            LoadedCharacter existing = cpuCache.get(key);
            if (existing != null) {
                return existing;
            }
        } finally {
            lock.unlock();
        }

        LoadedCharacter loaded = loader.load(key);

        lock.lock();
        try {
            LoadedCharacter existing = cpuCache.get(key);
            if (existing != null) {
                return existing;
            }
            cpuCache.put(key, loaded);
            trimLocked();
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    List<SkeletonAnimationResource> getOrLoadRaceEmotes(Path ffxiRoot, RaceGenderConfig race) throws IOException {
        if (ffxiRoot == null || race == null || !race.isPlayableRace()) {
            return List.of();
        }
        RaceEmoteKey key = new RaceEmoteKey(ffxiRoot.toAbsolutePath().normalize(), race);
        try {
            return raceEmoteCache.computeIfAbsent(key, k -> {
                try {
                    return CharacterModelLoader.loadRaceEmoteAnimations(k.normalizedRoot(), k.race());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    boolean hasLoadedRaceEmotes(Path ffxiRoot, RaceGenderConfig race) {
        if (ffxiRoot == null || race == null || !race.isPlayableRace()) {
            return false;
        }
        return raceEmoteCache.containsKey(new RaceEmoteKey(ffxiRoot.toAbsolutePath().normalize(), race));
    }

    void retainKeys(Set<K> pinnedKeys) {
        lock.lock();
        try {
            cpuCache.keySet().retainAll(pinnedKeys);
        } finally {
            lock.unlock();
        }
    }

    void clear() {
        lock.lock();
        try {
            cpuCache.clear();
        } finally {
            lock.unlock();
        }
        raceEmoteCache.clear();
    }

    private void trimLocked() {
        Iterator<Map.Entry<K, LoadedCharacter>> it = cpuCache.entrySet().iterator();
        while (cpuCache.size() > maxEntries && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}

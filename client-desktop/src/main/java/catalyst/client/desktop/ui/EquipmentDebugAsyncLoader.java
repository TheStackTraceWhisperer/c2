package catalyst.client.desktop.ui;

import catalyst.client.engine.TaskScheduler;
import catalyst.domain.character.ActorAppearance;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.CharacterAssetCache;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Coordinates asynchronous DAT parsing, equipment slot indexing, and lazy race emote loading
 * for {@link EquipmentDebugPanel} off the OpenGL thread with stale-generation suppression.
 */
@Slf4j
final class EquipmentDebugAsyncLoader implements AutoCloseable {

    private final TaskScheduler taskScheduler;
    private final ExecutorService backgroundExecutor;
    private final AtomicBoolean disposed = new AtomicBoolean(false);
    private final AtomicLong swapGen = new AtomicLong(0L);
    private final AtomicLong indexGen = new AtomicLong(0L);
    private final AtomicLong emoteGen = new AtomicLong(0L);

    EquipmentDebugAsyncLoader(TaskScheduler taskScheduler) {
        this(taskScheduler, Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "equipment-debug-loader");
            thread.setDaemon(true);
            return thread;
        }));
    }

    EquipmentDebugAsyncLoader(TaskScheduler taskScheduler, ExecutorService backgroundExecutor) {
        this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
    }

    long currentIndexGen() {
        return indexGen.get();
    }

    boolean isDisposed() {
        return disposed.get();
    }

    void invalidateSwapAndEmotes() {
        swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
    }

    boolean requestSwap(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            BiConsumer<CharacterInstance, RaceGenderConfig> onSwapReady,
            Consumer<String> onError
    ) {
        if (disposed.get() || ffxiRoot == null || assetCache == null || targetAppearance == null) {
            return false;
        }
        final long gen = swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
        final RaceGenderConfig raceForSwap = RaceGenderConfig.fromRaceIdOrDefault(
                targetAppearance.raceId(), RaceGenderConfig.HumeM);
        backgroundExecutor.execute(() -> EquipmentDebugSwapTask.runSwapBackground(
                disposed, swapGen, taskScheduler, gen, ffxiRoot, assetCache,
                targetAppearance, hiddenWeaponMask, raceForSwap, onSwapReady, onError));
        return true;
    }

    boolean requestSlotIndex(
            Path ffxiRoot,
            RaceGenderConfig race,
            Consumer<Map<ItemModelSlot, List<Integer>>> onSuccess,
            Consumer<Exception> onError
    ) {
        if (disposed.get() || ffxiRoot == null || race == null) {
            return false;
        }
        final long gen = indexGen.incrementAndGet();
        backgroundExecutor.execute(() -> runSlotIndexBackground(gen, ffxiRoot, race, onSuccess, onError));
        return true;
    }

    private void runSlotIndexBackground(
            long gen,
            Path ffxiRoot,
            RaceGenderConfig race,
            Consumer<Map<ItemModelSlot, List<Integer>>> onSuccess,
            Consumer<Exception> onError
    ) {
        if (EquipmentDebugSwapTask.isStale(disposed, indexGen, gen)) {
            return;
        }
        try {
            Map<ItemModelSlot, List<Integer>> snapshot =
                    EquipmentDebugSwapTask.buildSlotIndexSnapshot(disposed, indexGen, gen, ffxiRoot, race);
            if (snapshot != null && onSuccess != null) {
                EquipmentDebugSwapTask.postIfFresh(disposed, indexGen, taskScheduler, gen, () -> onSuccess.accept(snapshot));
            }
        } catch (Exception e) {
            EquipmentDebugSwapTask.postIfFresh(disposed, indexGen, taskScheduler, gen, () -> {
                log.debug("Failed indexing populated equipment slots for {}: {}", race.name(), e.getMessage());
                if (onError != null) {
                    onError.accept(e);
                }
            });
        }
    }

    boolean requestRaceEmotes(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            Consumer<List<SkeletonAnimationResource>> onSuccess,
            Consumer<Exception> onError
    ) {
        if (disposed.get() || ffxiRoot == null || assetCache == null || race == null || !race.isPlayableRace()) {
            return false;
        }
        final long gen = emoteGen.incrementAndGet();
        backgroundExecutor.execute(() -> runRaceEmotesBackground(gen, ffxiRoot, assetCache, race, onSuccess, onError));
        return true;
    }

    private void runRaceEmotesBackground(
            long gen,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            Consumer<List<SkeletonAnimationResource>> onSuccess,
            Consumer<Exception> onError
    ) {
        if (EquipmentDebugSwapTask.isStale(disposed, emoteGen, gen)) {
            return;
        }
        try {
            List<SkeletonAnimationResource> emotes = assetCache.getOrLoadRaceEmotes(ffxiRoot, race);
            if (onSuccess != null) {
                EquipmentDebugSwapTask.postIfFresh(disposed, emoteGen, taskScheduler, gen, () -> onSuccess.accept(emotes));
            }
        } catch (Exception e) {
            EquipmentDebugSwapTask.postIfFresh(disposed, emoteGen, taskScheduler, gen, () -> {
                log.warn("Failed loading race emote DATs for {}: {}", race.name(), e.getMessage());
                if (onError != null) {
                    onError.accept(e);
                }
            });
        }
    }

    boolean dispose() {
        if (disposed.compareAndSet(false, true)) {
            swapGen.incrementAndGet();
            indexGen.incrementAndGet();
            emoteGen.incrementAndGet();
            backgroundExecutor.shutdownNow();
            return true;
        }
        return false;
    }

    @Override
    public void close() {
        dispose();
    }
}

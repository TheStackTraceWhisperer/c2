package com.example.client.desktop.ui;

import com.example.client.desktop.concurrent.TaskScheduler;
import com.example.zone.dto.ActorAppearance;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.tables.FfxiModelIndex;
import com.ffxi.tables.ItemModelSlot;
import com.ffxi.tables.RaceGenderConfig;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.CharacterAssetCache;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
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
 * Package-private async background I/O &amp; generation-guarded task coordinator for {@link EquipmentDebugPanel}.
 *
 * <p>All disk I/O (DAT parsing, equipment slot indexing, and lazy race emote loading) runs on a dedicated
 * background executor; OpenGL buffer upload and actor swaps are marshaled onto the main render thread via
 * {@link TaskScheduler} and guarded by monotonic generation counters and a disposal flag.
 */
@Slf4j
final class EquipmentDebugAsyncLoader implements AutoCloseable {

    private final TaskScheduler taskScheduler;
    private final ExecutorService backgroundExecutor;
    private final AtomicLong swapGen = new AtomicLong(0L);
    private final AtomicLong indexGen = new AtomicLong(0L);
    private final AtomicLong emoteGen = new AtomicLong(0L);
    private final AtomicBoolean disposed = new AtomicBoolean(false);

    EquipmentDebugAsyncLoader(TaskScheduler taskScheduler) {
        this(taskScheduler, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "equipment-debug-loader");
            t.setDaemon(true);
            return t;
        }));
    }

    EquipmentDebugAsyncLoader(TaskScheduler taskScheduler, ExecutorService backgroundExecutor) {
        this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler must not be null");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor must not be null");
    }

    boolean isDisposed() {
        return disposed.get();
    }

    void invalidateSwapAndEmotes() {
        swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
    }

    long currentSwapGen() {
        return swapGen.get();
    }

    long currentIndexGen() {
        return indexGen.get();
    }

    long currentEmoteGen() {
        return emoteGen.get();
    }

    /**
     * Launches a two-stage asynchronous character hot-swap: Stage 1 parses DATs off-thread via
     * {@link CharacterAssetCache#getOrLoadActor(Path, ActorAppearance, int)}, and Stage 2 acquires
     * the shared GPU instance on the main thread via {@link TaskScheduler#runOnMainThread(Runnable)}.
     * Stale generations and post-disposal completions are discarded cleanly without leaking GPU refs.
     */
    boolean requestSwap(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            BiConsumer<AuthenticCharacterInstance, RaceGenderConfig> onSwapReady,
            Consumer<String> onError
    ) {
        if (disposed.get() || ffxiRoot == null || assetCache == null || targetAppearance == null) {
            return false;
        }
        final long gen = swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
        final RaceGenderConfig raceForSwap = RaceGenderConfig.fromRaceIdOrDefault(
                targetAppearance.raceId(), RaceGenderConfig.HumeM);

        backgroundExecutor.submit(() -> {
            if (isStale(swapGen, gen)) {
                return;
            }
            try {
                // Stage 1: CPU DAT load off the GL thread
                assetCache.getOrLoadActor(ffxiRoot, targetAppearance, hiddenWeaponMask);
                List<SkeletonAnimationResource> emotes = raceForSwap.isPlayableRace()
                        ? assetCache.getOrLoadRaceEmotes(ffxiRoot, raceForSwap)
                        : List.of();
                if (isStale(swapGen, gen)) {
                    return;
                }

                // Stage 2: GPU upload / shared acquisition & leak-free swap on the main GL thread
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(swapGen, gen)) {
                        return;
                    }
                    AuthenticCharacterInstance next = null;
                    boolean handedOff = false;
                    try {
                        next = assetCache.acquireInstance(ffxiRoot, targetAppearance, hiddenWeaponMask);
                        if (!emotes.isEmpty()) {
                            next.getLocomotion().setExtraAnimations(emotes);
                        }
                        if (onSwapReady != null) {
                            onSwapReady.accept(next, raceForSwap);
                            handedOff = true;
                        } else {
                            next.close();
                            handedOff = true;
                        }
                    } catch (Exception e) {
                        if (next != null && !handedOff) {
                            try {
                                next.close();
                            } catch (Exception ignored) {
                            }
                        }
                        String msg = errorMessage(e);
                        log.warn("EquipmentDebugPanel GL-thread swap failed: {}", msg, e);
                        if (onError != null) {
                            onError.accept(msg);
                        }
                    }
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(swapGen, gen)) {
                        return;
                    }
                    String msg = errorMessage(e);
                    log.warn("EquipmentDebugPanel background DAT load failed: {}", msg, e);
                    if (onError != null) {
                        onError.accept(msg);
                    }
                });
            }
        });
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

        backgroundExecutor.submit(() -> {
            if (isStale(indexGen, gen)) {
                return;
            }
            try {
                FfxiModelIndex index = FfxiModelIndex.getOrLoad(ffxiRoot);
                EnumMap<ItemModelSlot, List<Integer>> bySlot = new EnumMap<>(ItemModelSlot.class);
                for (ItemModelSlot slot : ItemModelSlot.values()) {
                    if (isStale(indexGen, gen)) {
                        return;
                    }
                    bySlot.put(slot, index.getPopulatedModelIds(race, slot));
                }
                Map<ItemModelSlot, List<Integer>> snapshot = Collections.unmodifiableMap(bySlot);
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(indexGen, gen)) {
                        return;
                    }
                    if (onSuccess != null) {
                        onSuccess.accept(snapshot);
                    }
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(indexGen, gen)) {
                        return;
                    }
                    log.debug("Failed indexing populated equipment slots for {}: {}", race.name(), e.getMessage());
                    if (onError != null) {
                        onError.accept(e);
                    }
                });
            }
        });
        return true;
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

        backgroundExecutor.submit(() -> {
            if (isStale(emoteGen, gen)) {
                return;
            }
            try {
                List<SkeletonAnimationResource> emotes = assetCache.getOrLoadRaceEmotes(ffxiRoot, race);
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(emoteGen, gen)) {
                        return;
                    }
                    if (onSuccess != null) {
                        onSuccess.accept(emotes);
                    }
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (isStale(emoteGen, gen)) {
                        return;
                    }
                    log.warn("Failed loading race emote DATs for {}: {}", race.name(), e.getMessage());
                    if (onError != null) {
                        onError.accept(e);
                    }
                });
            }
        });
        return true;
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

    private boolean isStale(AtomicLong counter, long expectedGen) {
        return disposed.get() || counter.get() != expectedGen;
    }

    private static String errorMessage(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }
}

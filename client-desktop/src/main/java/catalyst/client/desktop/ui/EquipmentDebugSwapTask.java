package catalyst.client.desktop.ui;

import catalyst.client.engine.TaskScheduler;
import catalyst.domain.character.ActorAppearance;
import catalyst.dat.model.SkeletonAnimationResource;
import catalyst.dat.tables.FfxiModelIndex;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.CharacterAssetCache;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Package-private background execution helpers for {@link EquipmentDebugAsyncLoader}.
 */
@Slf4j
final class EquipmentDebugSwapTask {

    private EquipmentDebugSwapTask() {
    }

    static void runSwapBackground(
            AtomicBoolean disposed,
            AtomicLong swapGen,
            TaskScheduler taskScheduler,
            long gen,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            RaceGenderConfig raceForSwap,
            BiConsumer<CharacterInstance, RaceGenderConfig> onSwapReady,
            Consumer<String> onError
    ) {
        if (isStale(disposed, swapGen, gen)) {
            return;
        }
        try {
            assetCache.getOrLoadActor(ffxiRoot, targetAppearance, hiddenWeaponMask);
            List<SkeletonAnimationResource> emotes = raceForSwap.isPlayableRace()
                    ? assetCache.getOrLoadRaceEmotes(ffxiRoot, raceForSwap)
                    : List.of();
            postIfFresh(disposed, swapGen, taskScheduler, gen, () -> applySwapOnMainThread(
                    ffxiRoot, assetCache, targetAppearance, hiddenWeaponMask, raceForSwap, emotes, onSwapReady, onError));
        } catch (Exception e) {
            postIfFresh(disposed, swapGen, taskScheduler, gen, () -> {
                String msg = errorMessage(e);
                log.warn("EquipmentDebugPanel background DAT load failed: {}", msg, e);
                if (onError != null) {
                    onError.accept(msg);
                }
            });
        }
    }

    private static void applySwapOnMainThread(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            RaceGenderConfig raceForSwap,
            List<SkeletonAnimationResource> emotes,
            BiConsumer<CharacterInstance, RaceGenderConfig> onSwapReady,
            Consumer<String> onError
    ) {
        CharacterInstance next = null;
        boolean handedOff = false;
        try {
            next = assetCache.acquireInstance(ffxiRoot, targetAppearance, hiddenWeaponMask);
            if (!emotes.isEmpty()) {
                next.getLocomotion().setExtraAnimations(emotes);
            }
            if (onSwapReady != null) {
                onSwapReady.accept(next, raceForSwap);
            } else {
                next.close();
            }
            handedOff = true;
        } catch (Exception e) {
            if (next != null && !handedOff) {
                try {
                    next.close();
                } catch (Exception ignored) {
                    log.debug("Failed closing unused character instance");
                }
            }
            String msg = errorMessage(e);
            log.warn("EquipmentDebugPanel GL-thread swap failed: {}", msg, e);
            if (onError != null) {
                onError.accept(msg);
            }
        }
    }

    static Map<ItemModelSlot, List<Integer>> buildSlotIndexSnapshot(
            AtomicBoolean disposed,
            AtomicLong indexGen,
            long gen,
            Path ffxiRoot,
            RaceGenderConfig race
    ) throws Exception {
        FfxiModelIndex index = FfxiModelIndex.getOrLoad(ffxiRoot);
        EnumMap<ItemModelSlot, List<Integer>> bySlot = new EnumMap<>(ItemModelSlot.class);
        for (ItemModelSlot slot : ItemModelSlot.values()) {
            if (isStale(disposed, indexGen, gen)) {
                return null;
            }
            bySlot.put(slot, index.getPopulatedModelIds(race, slot));
        }
        return Collections.unmodifiableMap(bySlot);
    }

    static void postIfFresh(
            AtomicBoolean disposed,
            AtomicLong counter,
            TaskScheduler taskScheduler,
            long gen,
            Runnable action
    ) {
        taskScheduler.runOnMainThread(() -> {
            if (!isStale(disposed, counter, gen)) {
                action.run();
            }
        });
    }

    static boolean isStale(AtomicBoolean disposed, AtomicLong counter, long gen) {
        return disposed.get() || counter.get() != gen;
    }

    private static String errorMessage(Throwable error) {
        return (error.getMessage() != null && !error.getMessage().isBlank())
                ? error.getMessage()
                : error.getClass().getSimpleName();
    }
}

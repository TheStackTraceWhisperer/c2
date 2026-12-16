package catalyst.client.desktop.ui;

import catalyst.client.engine.TaskScheduler;
import catalyst.domain.character.ActorAppearance;
import catalyst.dat.tables.ItemModelSlot;
import catalyst.client.engine.animation.AnimationClipEntry;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.CharacterAssetCache;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiTreeNodeFlags;
import imgui.type.ImBoolean;
import io.micronaut.context.annotation.Prototype;
import jakarta.inject.Inject;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * In-game ImGui debug panel for live hot-swapping player race, size, and equipment models,
 * overriding locomotion states / retail emotes, and inspecting {@link CharacterAssetCache} memory health.
 *
 * <p>All disk I/O is delegated to {@link EquipmentDebugAsyncLoader}; race/slot controls are owned by
 * {@link EquipmentDebugSlotEditor}; animation overrides &amp; emote browsing are owned by
 * {@link EquipmentDebugAnimationSection}.
 */
@Prototype
public class EquipmentDebugPanel implements AutoCloseable {

    public enum ClipFilterGroup {
        ALL("All"),
        LOCOMOTION("Locomotion"),
        SIT_REST("Sit & Rest"),
        EMOTES("Emotes"),
        ALL_RAW("All Raw IDs");

        public final String label;

        ClipFilterGroup(String label) {
            this.label = label;
        }
    }

    private static final String[] CLIP_GROUP_LABELS = Arrays.stream(ClipFilterGroup.values())
            .map(g -> g.label)
            .toArray(String[]::new);

    private final EquipmentDebugAsyncLoader asyncLoader;
    private final EquipmentDebugSlotEditor slotEditor = new EquipmentDebugSlotEditor();
    private final EquipmentDebugAnimationSection animationSection = new EquipmentDebugAnimationSection();
    private final EquipmentDebugCacheSection cacheSection = new EquipmentDebugCacheSection();

    private boolean visible = false;
    private boolean initializedFromDefault = false;
    private boolean pendingSwap = false;
    private String lastError = null;

    @Inject
    public EquipmentDebugPanel(TaskScheduler taskScheduler) {
        this.asyncLoader = new EquipmentDebugAsyncLoader(taskScheduler);
    }

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public void toggle() {
        this.visible = !this.visible;
    }

    /**
     * Renders the ImGui Equipment, Race, Animation &amp; Emote Debug window when visible.
     */
    public void render(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance defaultAppearance,
            CharacterInstance currentInstance,
            Consumer<CharacterInstance> onSwapInstance,
            Runnable onUnload
    ) {
        if (!visible || asyncLoader.isDisposed()) {
            return;
        }
        if (!initializedFromDefault) {
            applyAppearanceToControls(defaultAppearance);
            initializedFromDefault = true;
        }

        slotEditor.ensureRaceSlotsIndexed(asyncLoader, ffxiRoot);
        animationSection.ensureRaceEmotesLoadedIfPlayable(
                pendingSwap, asyncLoader, ffxiRoot, assetCache, slotEditor.selectedRace(), currentInstance);

        ImGui.setNextWindowPos(400, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(540, 760, ImGuiCond.Once);

        ImBoolean openFlag = new ImBoolean(visible);
        if (!ImGui.begin("Equipment, Race & Emote Debug [F5]###EquipmentDebugPanel", openFlag)) {
            visible = openFlag.get();
            ImGui.end();
            return;
        }
        visible = openFlag.get();
        renderStatusBanner();

        boolean needsSwap = renderSections(ffxiRoot, assetCache, defaultAppearance, currentInstance, onUnload);
        if (needsSwap && ffxiRoot != null && assetCache != null) {
            requestSwap(ffxiRoot, assetCache, buildAppearance(), activeHiddenWeaponMask(), onSwapInstance);
        }
        ImGui.end();
    }

    private void renderStatusBanner() {
        if (pendingSwap) {
            ImGui.textColored(0.95f, 0.85f, 0.25f, 1.0f, "Loading character DATs asynchronously...");
        } else if (lastError != null && !lastError.isBlank()) {
            ImGui.textColored(1.0f, 0.35f, 0.35f, 1.0f, "Error: " + lastError);
        }
    }

    private boolean renderSections(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance defaultAppearance,
            CharacterInstance currentInstance,
            Runnable onUnload
    ) {
        boolean needsSwap = false;
        if (ImGui.collapsingHeader("Race & Size", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= slotEditor.renderRaceAndSizeSection();
        }
        if (ImGui.collapsingHeader("Equipment Slots", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= slotEditor.renderEquipmentSlotsSection(currentInstance);
        }
        if (ImGui.collapsingHeader("Animation / State / Emote Override", ImGuiTreeNodeFlags.DefaultOpen)) {
            animationSection.render(
                    asyncLoader, ffxiRoot, assetCache, slotEditor.selectedRace(), currentInstance, CLIP_GROUP_LABELS);
        }
        if (ImGui.collapsingHeader("Cache & Lifecycle", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= cacheSection.render(
                    assetCache,
                    currentInstance,
                    () -> {
                        applyAppearanceToControls(defaultAppearance);
                        slotEditor.resetHiddenWeaponsAndIndexing();
                        animationSection.resetToDefaults(currentInstance);
                    },
                    () -> unloadLocalModel(onUnload));
        }
        return needsSwap;
    }

    void requestSwap(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            Consumer<CharacterInstance> onSwapInstance
    ) {
        if (asyncLoader.isDisposed() || ffxiRoot == null || assetCache == null || targetAppearance == null) {
            return;
        }
        animationSection.clearLoadingState();
        pendingSwap = true;
        lastError = null;

        boolean submitted = asyncLoader.requestSwap(
                ffxiRoot, assetCache, targetAppearance, hiddenWeaponMask,
                (next, raceForSwap) -> {
                    animationSection.applySavedAnimationSettings(next.getLocomotion());
                    if (onSwapInstance != null) {
                        onSwapInstance.accept(next);
                    } else {
                        next.close();
                    }
                    animationSection.updateEmoteTargetForSwap(raceForSwap);
                    if (cacheSection.isAutoEvictOnSwap()) {
                        assetCache.evictUnusedGpuAssets();
                    }
                    pendingSwap = false;
                    lastError = null;
                },
                errorMsg -> {
                    pendingSwap = false;
                    lastError = errorMsg;
                }
        );
        if (!submitted) {
            pendingSwap = false;
        }
    }

    void unloadLocalModel(Runnable onUnload) {
        asyncLoader.invalidateSwapAndEmotes();
        pendingSwap = false;
        animationSection.clearTargetAndLoading();
        if (onUnload != null) {
            onUnload.run();
        }
    }

    void applyAppearanceToControls(ActorAppearance appearance) {
        slotEditor.applyAppearanceToControls(appearance);
    }

    ActorAppearance buildAppearance() {
        return slotEditor.buildAppearance();
    }

    int activeHiddenWeaponMask() {
        return slotEditor.activeHiddenWeaponMask();
    }

    static boolean slotUsesNoneLabel(ItemModelSlot slot) {
        return EquipmentSlotModelSupport.slotUsesNoneLabel(slot);
    }

    static int stepPopulatedId(List<Integer> populatedIds, int currentId, int delta, boolean allowZero) {
        return EquipmentSlotModelSupport.stepPopulatedId(populatedIds, currentId, delta, allowZero);
    }

    static boolean matchesClipFilter(AnimationClipEntry entry, String filter, ClipFilterGroup group) {
        return EquipmentClipBrowserSection.matchesClipFilterByName(
                entry, filter, group != null ? group.name() : null);
    }

    public void dispose() {
        if (asyncLoader.dispose()) {
            pendingSwap = false;
            animationSection.clearLoadingState();
            slotEditor.clearIndexingFlag();
        }
    }

    @Override
    public void close() {
        dispose();
    }
}

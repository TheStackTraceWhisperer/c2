package com.example.client.desktop.ui;

import com.example.client.desktop.concurrent.TaskScheduler;
import com.example.zone.dto.ActorAppearance;
import com.example.zone.dto.ActorLookType;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.model.SkeletonMeshOcclusion;
import com.ffxi.tables.FfxiModelIndex;
import com.ffxi.tables.ItemModelSlot;
import com.ffxi.tables.RaceGenderConfig;
import com.ffxi.viewer.AuthenticCharacterInstance;
import com.ffxi.viewer.AuthenticLocomotionController;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.ClipCategory;
import com.ffxi.viewer.AuthenticLocomotionController.OverrideMode;
import com.ffxi.viewer.CharacterAssetCache;
import com.ffxi.viewer.model.LoadedCharacter;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiInputTextFlags;
import imgui.flag.ImGuiTreeNodeFlags;
import imgui.type.ImBoolean;
import imgui.type.ImInt;
import imgui.type.ImString;
import io.micronaut.context.annotation.Prototype;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * In-game ImGui debug panel for live hot-swapping player race, size, and equipment models,
 * overriding locomotion states / retail emotes, and inspecting {@link CharacterAssetCache} memory health.
 *
 * <p>All disk I/O (DAT parsing, equipment slot indexing, and lazy race emote loading) runs on a dedicated
 * single-thread background executor; OpenGL buffer upload and actor swaps are marshaled onto the main
 * render thread via {@link TaskScheduler} and guarded by a monotonic generation counter and disposal flag.
 */
@Slf4j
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

    private static final RaceGenderConfig[] PLAYABLE_RACES = Arrays.stream(RaceGenderConfig.values())
            .filter(RaceGenderConfig::isPlayableRace)
            .toArray(RaceGenderConfig[]::new);

    private static final RaceGenderConfig[] ALL_RACES = RaceGenderConfig.values();

    private static final String[] SIZE_LABELS = {"S (0)", "M (1)", "L (2)"};

    private static final String[] CLIP_GROUP_LABELS = Arrays.stream(ClipFilterGroup.values())
            .map(g -> g.label)
            .toArray(String[]::new);

    private final TaskScheduler taskScheduler;
    private final ExecutorService backgroundExecutor;
    private final AtomicLong swapGen = new AtomicLong(0L);
    private final AtomicLong indexGen = new AtomicLong(0L);
    private final AtomicLong emoteGen = new AtomicLong(0L);
    private final AtomicBoolean disposed = new AtomicBoolean(false);

    private boolean visible = false;
    private boolean initializedFromDefault = false;

    // Race, size & equipment state
    private RaceGenderConfig selectedRace = RaceGenderConfig.HumeM;
    private int selectedSize = 1;
    private boolean includeNpcRaces = false;
    private boolean showHiddenWeaponSlots = false;
    private final EnumMap<ItemModelSlot, Integer> slotModelIds = new EnumMap<>(ItemModelSlot.class);
    private final EnumMap<ItemModelSlot, ImString> slotComboFilters = new EnumMap<>(ItemModelSlot.class);
    private final EnumMap<ItemModelSlot, ImInt> slotDirectInputs = new EnumMap<>(ItemModelSlot.class);

    // Lazily indexed populated model IDs for the currently selected race
    private RaceGenderConfig indexedRace = null;
    private boolean indexingSlots = false;
    private Map<ItemModelSlot, List<Integer>> populatedIdsBySlot = Map.of();

    // Async swap & cache lifecycle state
    private boolean pendingSwap = false;
    private String lastError = null;
    private String lastCacheAction = null;
    private boolean autoEvictOnSwap = false;

    // Emote loading & clip browser state
    private RaceGenderConfig emoteTargetRace = null;
    private boolean loadingEmotes = false;
    private final ImString clipSearchFilter = new ImString("", 64);
    private final ImInt clipGroupIndex = new ImInt(0);

    // Persisted animation override preferences across equipment hot-swaps
    private OverrideMode savedOverrideMode = OverrideMode.AUTO;
    private AuthenticLocomotionController.State savedOverrideState = AuthenticLocomotionController.State.IDLE;
    private String savedOverrideClipId = null;
    private boolean savedPaused = false;
    private boolean savedLooping = true;
    private float savedPlaybackSpeed = 1.0f;
    private boolean savedCancelOnMove = true;

    @Inject
    public EquipmentDebugPanel(TaskScheduler taskScheduler) {
        this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler must not be null");
        this.backgroundExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "equipment-debug-loader");
            t.setDaemon(true);
            return t;
        });
        for (ItemModelSlot slot : ItemModelSlot.values()) {
            slotModelIds.put(slot, 0);
            slotComboFilters.put(slot, new ImString("", 32));
            slotDirectInputs.put(slot, new ImInt(0));
        }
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
     *
     * @param ffxiRoot          retail FFXI installation root
     * @param assetCache        shared {@link CharacterAssetCache} from the active scene
     * @param defaultAppearance the local player's original character appearance (used on init &amp; Reset)
     * @param currentInstance   the local player's active visual instance (may be {@code null} if unloaded)
     * @param onSwapInstance    main-thread callback that installs a newly acquired {@link AuthenticCharacterInstance}
     * @param onUnload          main-thread callback that unloads and closes the local player's visual model
     */
    public void render(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance defaultAppearance,
            AuthenticCharacterInstance currentInstance,
            Consumer<AuthenticCharacterInstance> onSwapInstance,
            Runnable onUnload
    ) {
        if (!visible || disposed.get()) {
            return;
        }

        if (!initializedFromDefault) {
            applyAppearanceToControls(defaultAppearance);
            initializedFromDefault = true;
        }

        ensureRaceSlotsIndexed(ffxiRoot, selectedRace);
        ensureRaceEmotesLoadedIfPlayable(ffxiRoot, assetCache, selectedRace, currentInstance);

        ImGui.setNextWindowPos(400, 20, ImGuiCond.Once);
        ImGui.setNextWindowSize(540, 760, ImGuiCond.Once);

        ImBoolean openFlag = new ImBoolean(visible);
        if (!ImGui.begin("Equipment, Race & Emote Debug [F5]###EquipmentDebugPanel", openFlag)) {
            visible = openFlag.get();
            ImGui.end();
            return;
        }
        visible = openFlag.get();

        if (pendingSwap) {
            ImGui.textColored(0.95f, 0.85f, 0.25f, 1.0f, "Loading character DATs asynchronously...");
        } else if (lastError != null && !lastError.isBlank()) {
            ImGui.textColored(1.0f, 0.35f, 0.35f, 1.0f, "Error: " + lastError);
        }

        boolean needsSwap = false;

        if (ImGui.collapsingHeader("Race & Size", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= renderRaceAndSizeSection();
        }

        if (ImGui.collapsingHeader("Equipment Slots", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= renderEquipmentSlotsSection(currentInstance);
        }

        if (ImGui.collapsingHeader("Animation / State / Emote Override", ImGuiTreeNodeFlags.DefaultOpen)) {
            renderAnimationSection(ffxiRoot, assetCache, currentInstance);
        }

        if (ImGui.collapsingHeader("Cache & Lifecycle", ImGuiTreeNodeFlags.DefaultOpen)) {
            needsSwap |= renderCacheAndLifecycleSection(
                    ffxiRoot,
                    assetCache,
                    defaultAppearance,
                    currentInstance,
                    onSwapInstance,
                    onUnload
            );
        }

        if (needsSwap && ffxiRoot != null && assetCache != null) {
            requestSwap(ffxiRoot, assetCache, buildAppearance(), activeHiddenWeaponMask(), onSwapInstance);
        }

        ImGui.end();
    }

    // -------------------------------------------------------------------------
    // UI Sections
    // -------------------------------------------------------------------------

    private boolean renderRaceAndSizeSection() {
        boolean changed = false;

        ImBoolean npcToggle = new ImBoolean(includeNpcRaces);
        if (ImGui.checkbox("Include NPC / Chocobo races", npcToggle)) {
            includeNpcRaces = npcToggle.get();
            if (!includeNpcRaces && !selectedRace.isPlayableRace()) {
                selectedRace = RaceGenderConfig.HumeM;
                changed = true;
            }
        }

        RaceGenderConfig[] raceChoices = includeNpcRaces ? ALL_RACES : PLAYABLE_RACES;
        String[] raceLabels = new String[raceChoices.length];
        int currentRaceIdx = 0;
        for (int i = 0; i < raceChoices.length; i++) {
            raceLabels[i] = raceChoices[i].name() + " (" + raceChoices[i].index + ")";
            if (raceChoices[i] == selectedRace) {
                currentRaceIdx = i;
            }
        }

        ImInt raceSelection = new ImInt(currentRaceIdx);
        if (ImGui.combo("Race", raceSelection, raceLabels)) {
            int idx = raceSelection.get();
            if (idx >= 0 && idx < raceChoices.length && raceChoices[idx] != selectedRace) {
                selectedRace = raceChoices[idx];
                sanitizeSlotsForRace(selectedRace);
                changed = true;
            }
        }

        ImGui.text("Size:");
        for (int s = 0; s < SIZE_LABELS.length; s++) {
            ImGui.sameLine();
            if (ImGui.radioButton(SIZE_LABELS[s] + "##Size" + s, selectedSize == s)) {
                if (selectedSize != s) {
                    selectedSize = s;
                    changed = true;
                }
            }
        }

        return changed;
    }

    private boolean renderEquipmentSlotsSection(AuthenticCharacterInstance currentInstance) {
        boolean changed = false;

        if (indexingSlots) {
            ImGui.textDisabled("Indexing populated retail DATs for " + selectedRace.name() + "...");
        }

        ImBoolean showHiddenWep = new ImBoolean(showHiddenWeaponSlots);
        if (ImGui.checkbox("Show hidden weapon slots (wep2)", showHiddenWep)) {
            showHiddenWeaponSlots = showHiddenWep.get();
            changed = true;
        }

        Map<ItemModelSlot, LoadedCharacter.SlotLoadInfo> slotInfos =
                (currentInstance != null && currentInstance.getCharacter() != null)
                        ? currentInstance.getCharacter().slotLoadInfos()
                        : Map.of();

        for (ItemModelSlot slot : ItemModelSlot.values()) {
            boolean disabled = isSlotDisabledForRace(selectedRace, slot);
            int currentId = slotModelIds.getOrDefault(slot, 0);
            List<Integer> populated = populatedIdsBySlot.getOrDefault(slot, List.of());
            boolean usesNoneLabel = slotUsesNoneLabel(slot);

            ImGui.pushID(slot.name());
            if (disabled) {
                ImGui.beginDisabled(true);
            }

            ImGui.alignTextToFramePadding();
            ImGui.text(String.format("%-6s", slot.name()));
            ImGui.sameLine();

            if (ImGui.smallButton("<")) {
                int nextId = stepPopulatedId(populated, currentId, -1, true);
                if (nextId != currentId) {
                    setSlotModelId(slot, nextId);
                    changed = true;
                }
            }
            ImGui.sameLine();

            if (ImGui.smallButton(">")) {
                int nextId = stepPopulatedId(populated, currentId, +1, true);
                if (nextId != currentId) {
                    setSlotModelId(slot, nextId);
                    changed = true;
                }
            }
            ImGui.sameLine();

            // Searchable dropdown of populated IDs
            ImGui.setNextItemWidth(110.0f);
            String zeroLabel = usesNoneLabel ? "0 (None)" : "0 (Default)";
            String preview = currentId == 0
                    ? zeroLabel
                    : "#" + currentId + (populated.isEmpty() ? "" : " (" + populated.size() + ")");
            if (ImGui.beginCombo("##combo", preview)) {
                ImString filter = slotComboFilters.get(slot);
                ImGui.setNextItemWidth(-1.0f);
                ImGui.inputTextWithHint("##filter", "Filter ID...", filter);
                String filterText = filter.get().trim();
                String lowerFilter = filterText.toLowerCase(Locale.ROOT);

                if (filterText.isEmpty() || zeroLabel.toLowerCase(Locale.ROOT).contains(lowerFilter)) {
                    if (ImGui.selectable(zeroLabel, currentId == 0)) {
                        if (currentId != 0) {
                            setSlotModelId(slot, 0);
                            changed = true;
                        }
                    }
                }
                for (int candidate : populated) {
                    if (candidate == 0) {
                        continue;
                    }
                    String candStr = Integer.toString(candidate);
                    if (!filterText.isEmpty() && !candStr.contains(filterText)) {
                        continue;
                    }
                    if (ImGui.selectable("#" + candidate, candidate == currentId)) {
                        if (candidate != currentId) {
                            setSlotModelId(slot, candidate);
                            changed = true;
                        }
                    }
                }
                ImGui.endCombo();
            }
            ImGui.sameLine();

            // Direct int input for arbitrary ID testing (including unpopulated fallback testing)
            ImInt direct = slotDirectInputs.get(slot);
            ImGui.setNextItemWidth(68.0f);
            boolean enterPressed = ImGui.inputInt("##raw", direct, 0, 0, ImGuiInputTextFlags.EnterReturnsTrue);
            boolean deactivatedAfterEdit = ImGui.isItemDeactivatedAfterEdit();
            if (enterPressed || deactivatedAfterEdit) {
                int clamped = Math.clamp(direct.get(), 0, 0x0FFF);
                direct.set(clamped);
                if (clamped != currentId) {
                    setSlotModelId(slot, clamped);
                    changed = true;
                }
            } else if (ImGui.isItemDeactivated() && direct.get() != currentId) {
                direct.set(currentId);
            }
            ImGui.sameLine();

            if (ImGui.smallButton("0")) {
                if (currentId != 0) {
                    setSlotModelId(slot, 0);
                    changed = true;
                }
            }

            if (disabled) {
                ImGui.endDisabled();
            }

            // Inline load status badge & DAT tooltip
            ImGui.sameLine();
            renderSlotStatusBadge(slot, disabled, slotInfos.get(slot));

            ImGui.popID();
        }

        return changed;
    }

    private static void renderSlotStatusBadge(
            ItemModelSlot slot,
            boolean disabled,
            LoadedCharacter.SlotLoadInfo info
    ) {
        if (disabled) {
            ImGui.textDisabled("N/A");
            return;
        }
        if (info == null) {
            ImGui.textDisabled("--");
            return;
        }

        if (info.fallbackToZero()) {
            ImGui.textColored(1.0f, 0.72f, 0.2f, 1.0f,
                    String.format("[FALLBACK->0] M:%d T:%d", info.meshCount(), info.textureCount()));
        } else if (slotUsesNoneLabel(slot) && info.requestedId() == 0) {
            ImGui.textDisabled("None");
        } else if (info.meshCount() == 0 && info.requestedId() != 0) {
            ImGui.textColored(1.0f, 0.45f, 0.45f, 1.0f, "[EMPTY]");
        } else {
            ImGui.textColored(0.55f, 0.92f, 0.65f, 1.0f,
                    String.format("#%d M:%d T:%d", info.actualId(), info.meshCount(), info.textureCount()));
        }

        if (ImGui.isItemHovered()) {
            ImGui.beginTooltip();
            ImGui.text("Slot: " + slot.name());
            ImGui.text("Requested ID: " + info.requestedId() + "  |  Actual ID: " + info.actualId());
            if (info.fallbackToZero()) {
                ImGui.textColored(1.0f, 0.72f, 0.2f, 1.0f, "Fell back to default model 0");
            }
            ImGui.text("Meshes: " + info.meshCount() + "  |  Textures: " + info.textureCount());
            ImGui.text("DAT: " + (info.datPath() != null ? info.datPath() : "(none)"));
            ImGui.endTooltip();
        }
    }

    private void renderAnimationSection(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            AuthenticCharacterInstance currentInstance
    ) {
        if (currentInstance == null) {
            ImGui.textDisabled("No active local character model loaded.");
            return;
        }

        AuthenticLocomotionController controller = currentInstance.getLocomotion();
        OverrideMode activeMode = controller.getOverrideMode();

        // Sync persisted state if movement auto-canceled override
        if (activeMode == OverrideMode.AUTO && savedOverrideMode != OverrideMode.AUTO) {
            savedOverrideMode = OverrideMode.AUTO;
        }

        ImGui.text("Active Mode: " + formatActiveMode(controller));

        // Quick state buttons
        if (renderModeButton("Auto", activeMode == OverrideMode.AUTO)) {
            controller.transitionToAuto();
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Idle", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.IDLE)) {
            controller.setOverrideState(AuthenticLocomotionController.State.IDLE);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Walk", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.WALK)) {
            controller.setOverrideState(AuthenticLocomotionController.State.WALK);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Run", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.RUN)) {
            controller.setOverrideState(AuthenticLocomotionController.State.RUN);
            captureAnimationSettings(controller);
        }

        if (renderModeButton("Rest / Heal", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.REST)) {
            controller.setOverrideState(AuthenticLocomotionController.State.REST);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Sit", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.SIT)) {
            controller.setOverrideState(AuthenticLocomotionController.State.SIT);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Combat", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.COMBAT)) {
            controller.setOverrideState(AuthenticLocomotionController.State.COMBAT);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("Dead", activeMode == OverrideMode.STATE && controller.getOverrideState() == AuthenticLocomotionController.State.DEAD)) {
            controller.setOverrideState(AuthenticLocomotionController.State.DEAD);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();
        if (renderModeButton("T-Pose", activeMode == OverrideMode.T_POSE)) {
            controller.setOverrideTPose();
            captureAnimationSettings(controller);
        }

        ImGui.separator();

        // Playback controls
        boolean isPaused = controller.isOverridePaused();
        if (ImGui.button(isPaused ? "Play" : "Pause")) {
            controller.setOverridePaused(!isPaused);
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();

        ImBoolean loopBox = new ImBoolean(controller.isOverrideLooping());
        if (ImGui.checkbox("Loop", loopBox)) {
            controller.setOverrideLooping(loopBox.get());
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();

        ImBoolean cancelBox = new ImBoolean(controller.isCancelOverrideOnMove());
        if (ImGui.checkbox("Cancel on Move", cancelBox)) {
            controller.setCancelOverrideOnMove(cancelBox.get());
            captureAnimationSettings(controller);
        }
        ImGui.sameLine();

        if (ImGui.button("Reset to Auto")) {
            controller.clearOverride();
            controller.setOverridePlaybackSpeed(1.0f);
            controller.setOverrideLooping(true);
            controller.setOverridePaused(false);
            captureAnimationSettings(controller);
        }

        float[] speedArr = {controller.getOverridePlaybackSpeed()};
        if (ImGui.sliderFloat("Speed", speedArr,
                AuthenticLocomotionController.MIN_OVERRIDE_SPEED,
                AuthenticLocomotionController.MAX_OVERRIDE_SPEED,
                "%.2fx")) {
            controller.setOverridePlaybackSpeed(speedArr[0]);
            captureAnimationSettings(controller);
        }

        float duration = controller.getActiveOverrideDurationSeconds();
        float maxScrub = duration > 0.0f ? duration : 2.0f;
        double currentTime = controller.getOverrideTime();
        float displayTime = (duration > 0.0f && controller.isOverrideLooping() && !controller.isPlayingTransition())
                ? (float) (currentTime % duration)
                : (float) Math.min(currentTime, maxScrub);
        float[] timeArr = {displayTime};
        if (ImGui.sliderFloat("Time", timeArr, 0.0f, maxScrub, "%.2fs")) {
            controller.setOverrideTime(timeArr[0]);
        }

        ImGui.separator();

        // Lazy retail race emote loader + grouped/searchable clip browser
        boolean hasEmotes = assetCache != null && ffxiRoot != null
                && assetCache.hasLoadedRaceEmotes(ffxiRoot, selectedRace);
        if (selectedRace.isPlayableRace()) {
            if (loadingEmotes) {
                ImGui.textDisabled("Loading retail emote DATs for " + selectedRace.name() + "...");
            } else {
                if (ImGui.button(hasEmotes ? "Reload Race Emotes" : "Load Race Emotes")) {
                    loadRaceEmotesAsync(ffxiRoot, assetCache, selectedRace, currentInstance);
                }
                ImGui.sameLine();
                ImGui.textDisabled(hasEmotes
                        ? "Emotes loaded (" + controller.getAvailableClips().size() + " clips)"
                        : "Click to load retail emotes");
            }
        } else {
            ImGui.textDisabled("Emote DATs apply to playable races (" + controller.getAvailableClips().size() + " base clips)");
        }

        ImGui.setNextItemWidth(160.0f);
        ImGui.combo("Group", clipGroupIndex, CLIP_GROUP_LABELS);
        ImGui.sameLine();
        ImGui.setNextItemWidth(-1.0f);
        ImGui.inputTextWithHint("##clipSearch", "Search emotes / raw IDs...", clipSearchFilter);

        ClipFilterGroup selectedGroup = ClipFilterGroup.values()[Math.clamp(clipGroupIndex.get(), 0, ClipFilterGroup.values().length - 1)];
        String search = clipSearchFilter.get();
        AnimationClipEntry activeClip = controller.getOverrideClip();

        if (ImGui.beginChild("##ClipBrowser", 0.0f, 180.0f, true)) {
            int shown = 0;
            for (AnimationClipEntry entry : controller.getAvailableClips()) {
                if (!matchesClipFilter(entry, search, selectedGroup)) {
                    continue;
                }
                shown++;
                boolean selected = activeMode == OverrideMode.CLIP
                        && activeClip != null
                        && activeClip.clipId().equals(entry.clipId());
                String label = selectedGroup == ClipFilterGroup.ALL_RAW
                        ? String.format("%-8s  %s  (%.2fs)##clip_%s", entry.clipId(), entry.displayName(), entry.durationSeconds(), entry.clipId())
                        : String.format("%s [%s]  (%.2fs)##clip_%s", entry.displayName(), entry.clipId(), entry.durationSeconds(), entry.clipId());
                if (ImGui.selectable(label, selected)) {
                    controller.setOverrideClip(entry);
                    captureAnimationSettings(controller);
                }
            }
            if (shown == 0) {
                ImGui.textDisabled("No matching clips.");
            }
            ImGui.endChild();
        }
    }

    private boolean renderCacheAndLifecycleSection(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance defaultAppearance,
            AuthenticCharacterInstance currentInstance,
            Consumer<AuthenticCharacterInstance> onSwapInstance,
            Runnable onUnload
    ) {
        boolean needsSwap = false;

        if (ImGui.button("Unload Local Model")) {
            unloadLocalModel(onUnload);
            lastCacheAction = "Unloaded local character visual model";
        }
        ImGui.sameLine();
        if (ImGui.button("Reload Current")) {
            needsSwap = true;
            lastCacheAction = "Queued reload of current appearance";
        }
        ImGui.sameLine();
        if (ImGui.button("Reset to Character Defaults")) {
            applyAppearanceToControls(defaultAppearance);
            showHiddenWeaponSlots = false;
            savedOverrideMode = OverrideMode.AUTO;
            savedOverrideClipId = null;
            savedPaused = false;
            savedLooping = true;
            savedPlaybackSpeed = 1.0f;
            if (currentInstance != null) {
                currentInstance.getLocomotion().clearOverride();
            }
            needsSwap = true;
            lastCacheAction = "Reset to character default appearance";
        }

        if (assetCache != null) {
            if (ImGui.button("Evict Unused GPU")) {
                int evicted = assetCache.evictUnusedGpuAssets();
                lastCacheAction = "Evicted " + evicted + " unused GPU bundle(s)";
            }
            ImGui.sameLine();
            if (ImGui.button("Evict Unused GPU+CPU")) {
                int evicted = assetCache.evictUnusedAssets();
                lastCacheAction = "Evicted " + evicted + " unused GPU bundle(s) & trimmed CPU cache";
            }
            ImGui.sameLine();
            ImBoolean autoEvict = new ImBoolean(autoEvictOnSwap);
            if (ImGui.checkbox("Auto-evict on swap", autoEvict)) {
                autoEvictOnSwap = autoEvict.get();
            }

            CharacterAssetCache.CacheStats stats = assetCache.getStats();
            ImGui.separator();
            ImGui.text(String.format("CPU Cache: %d  |  GPU Cache: %d (Pinned: %d, Evictable: %d)",
                    stats.cpuEntries(), stats.gpuEntries(), stats.pinnedGpuEntries(), stats.evictableGpuEntries()));
            ImGui.text(String.format("Active Refs: %d  |  GPU Meshes: %d  |  Atlas Textures: %d",
                    stats.totalActiveRefs(), stats.totalMeshBuffers(), stats.totalAtlasTextures()));
        }

        if (lastCacheAction != null) {
            ImGui.textDisabled(lastCacheAction);
        }

        return needsSwap;
    }

    private static boolean renderModeButton(String label, boolean active) {
        if (active) {
            ImGui.pushStyleColor(ImGuiCol.Button, 0.20f, 0.55f, 0.30f, 1.0f);
            ImGui.pushStyleColor(ImGuiCol.ButtonHovered, 0.25f, 0.65f, 0.36f, 1.0f);
        }
        boolean clicked = ImGui.button(label);
        if (active) {
            ImGui.popStyleColor(2);
        }
        return clicked;
    }

    private static String formatActiveMode(AuthenticLocomotionController controller) {
        String transSuffix = controller.isPlayingTransition()
                ? " (" + controller.getActiveTransitionDisplayName() + " [" + controller.getActiveTransitionClipId() + "])"
                : "";
        return switch (controller.getOverrideMode()) {
            case AUTO -> "AUTO (" + controller.getTargetState().name() + ")" + transSuffix;
            case STATE -> "STATE: " + controller.getOverrideState().name() + transSuffix;
            case T_POSE -> "T-POSE";
            case CLIP -> {
                AnimationClipEntry clip = controller.getOverrideClip();
                yield clip != null ? "CLIP: " + clip.displayName() + " [" + clip.clipId() + "]" : "CLIP";
            }
        };
    }

    // -------------------------------------------------------------------------
    // Async Two-Stage Hot-Swap, Indexing & Emote Loading
    // -------------------------------------------------------------------------

    /**
     * Launches a two-stage asynchronous character hot-swap: Stage 1 parses DATs off-thread via
     * {@link CharacterAssetCache#getOrLoadActor(Path, ActorAppearance, int)}, and Stage 2 acquires
     * the shared GPU instance on the main thread via {@link TaskScheduler#runOnMainThread(Runnable)}.
     * Stale generations and post-disposal completions are discarded cleanly without leaking GPU refs.
     */
    void requestSwap(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            ActorAppearance targetAppearance,
            int hiddenWeaponMask,
            Consumer<AuthenticCharacterInstance> onSwapInstance
    ) {
        if (disposed.get() || ffxiRoot == null || assetCache == null || targetAppearance == null) {
            return;
        }
        final long gen = swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
        loadingEmotes = false;
        final RaceGenderConfig raceForSwap = RaceGenderConfig.fromRaceIdOrDefault(targetAppearance.raceId(), RaceGenderConfig.HumeM);
        pendingSwap = true;
        lastError = null;

        backgroundExecutor.submit(() -> {
            if (disposed.get() || swapGen.get() != gen) {
                return;
            }
            try {
                // Stage 1: CPU DAT load off the GL thread
                assetCache.getOrLoadActor(ffxiRoot, targetAppearance, hiddenWeaponMask);
                List<SkeletonAnimationResource> emotes = raceForSwap.isPlayableRace()
                        ? assetCache.getOrLoadRaceEmotes(ffxiRoot, raceForSwap)
                        : List.of();
                if (disposed.get() || swapGen.get() != gen) {
                    return;
                }

                // Stage 2: GPU upload / shared acquisition & leak-free swap on the main GL thread
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || swapGen.get() != gen) {
                        return;
                    }
                    AuthenticCharacterInstance next = null;
                    boolean handedOff = false;
                    try {
                        next = assetCache.acquireInstance(ffxiRoot, targetAppearance, hiddenWeaponMask);
                        if (!emotes.isEmpty()) {
                            next.getLocomotion().setExtraAnimations(emotes);
                        }
                        applySavedAnimationSettings(next.getLocomotion());
                        if (onSwapInstance != null) {
                            onSwapInstance.accept(next);
                            handedOff = true;
                        } else {
                            next.close();
                            handedOff = true;
                        }
                        emoteTargetRace = raceForSwap.isPlayableRace() ? raceForSwap : null;
                        if (autoEvictOnSwap) {
                            assetCache.evictUnusedGpuAssets();
                        }
                        pendingSwap = false;
                        lastError = null;
                    } catch (Exception e) {
                        if (next != null && !handedOff) {
                            try {
                                next.close();
                            } catch (Exception ignored) {
                            }
                        }
                        pendingSwap = false;
                        lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                        log.warn("EquipmentDebugPanel GL-thread swap failed: {}", lastError, e);
                    }
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || swapGen.get() != gen) {
                        return;
                    }
                    pendingSwap = false;
                    lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    log.warn("EquipmentDebugPanel background DAT load failed: {}", lastError, e);
                });
            }
        });
    }

    void unloadLocalModel(Runnable onUnload) {
        swapGen.incrementAndGet();
        emoteGen.incrementAndGet();
        pendingSwap = false;
        loadingEmotes = false;
        emoteTargetRace = null;
        if (onUnload != null) {
            onUnload.run();
        }
    }

    private void ensureRaceSlotsIndexed(Path ffxiRoot, RaceGenderConfig race) {
        if (ffxiRoot == null || race == null || race == indexedRace || disposed.get()) {
            return;
        }
        indexedRace = race;
        indexingSlots = true;
        populatedIdsBySlot = Map.of();
        final long gen = indexGen.incrementAndGet();

        backgroundExecutor.submit(() -> {
            if (disposed.get() || indexGen.get() != gen) {
                return;
            }
            try {
                FfxiModelIndex index = FfxiModelIndex.getOrLoad(ffxiRoot);
                EnumMap<ItemModelSlot, List<Integer>> bySlot = new EnumMap<>(ItemModelSlot.class);
                for (ItemModelSlot slot : ItemModelSlot.values()) {
                    if (disposed.get() || indexGen.get() != gen) {
                        return;
                    }
                    bySlot.put(slot, index.getPopulatedModelIds(race, slot));
                }
                Map<ItemModelSlot, List<Integer>> snapshot = Collections.unmodifiableMap(bySlot);
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || indexGen.get() != gen) {
                        return;
                    }
                    this.populatedIdsBySlot = snapshot;
                    this.indexingSlots = false;
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || indexGen.get() != gen) {
                        return;
                    }
                    this.indexingSlots = false;
                    log.debug("Failed indexing populated equipment slots for {}: {}", race.name(), e.getMessage());
                });
            }
        });
    }

    private void ensureRaceEmotesLoadedIfPlayable(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            AuthenticCharacterInstance currentInstance
    ) {
        if (pendingSwap || ffxiRoot == null || assetCache == null || race == null || !race.isPlayableRace() || currentInstance == null) {
            return;
        }
        if (race == emoteTargetRace) {
            return;
        }
        emoteTargetRace = race;
        loadRaceEmotesAsync(ffxiRoot, assetCache, race, currentInstance);
    }

    private void loadRaceEmotesAsync(
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            AuthenticCharacterInstance currentInstance
    ) {
        if (disposed.get() || ffxiRoot == null || assetCache == null || race == null || !race.isPlayableRace()) {
            return;
        }
        loadingEmotes = true;
        final long gen = emoteGen.incrementAndGet();
        backgroundExecutor.submit(() -> {
            if (disposed.get() || emoteGen.get() != gen) {
                return;
            }
            try {
                List<SkeletonAnimationResource> emotes = assetCache.getOrLoadRaceEmotes(ffxiRoot, race);
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || emoteGen.get() != gen) {
                        return;
                    }
                    loadingEmotes = false;
                    if (currentInstance != null && !emotes.isEmpty()) {
                        currentInstance.getLocomotion().setExtraAnimations(emotes);
                    }
                });
            } catch (Exception e) {
                taskScheduler.runOnMainThread(() -> {
                    if (disposed.get() || emoteGen.get() != gen) {
                        return;
                    }
                    loadingEmotes = false;
                    log.warn("Failed loading race emote DATs for {}: {}", race.name(), e.getMessage());
                });
            }
        });
    }

    // -------------------------------------------------------------------------
    // Pure State & Filter Helpers
    // -------------------------------------------------------------------------

    void applyAppearanceToControls(ActorAppearance appearance) {
        ActorAppearance resolved = (appearance != null && appearance.lookType() != ActorLookType.NONE)
                ? appearance
                : ActorAppearance.forPlayer(RaceGenderConfig.HumeM.index, 0, 1);

        RaceGenderConfig race = (resolved.lookType() == ActorLookType.CHOCOBO)
                ? RaceGenderConfig.fromRaceIdOrDefault(resolved.raceId(), RaceGenderConfig.Chocobo)
                : RaceGenderConfig.fromRaceIdOrDefault(resolved.raceId(), RaceGenderConfig.HumeM);
        this.selectedRace = race;
        if (!race.isPlayableRace()) {
            this.includeNpcRaces = true;
        }
        this.selectedSize = Math.clamp(resolved.size(), 0, 2);

        setSlotModelId(ItemModelSlot.Face, ActorAppearance.stripSlotPrefix(resolved.faceId()));
        setSlotModelId(ItemModelSlot.Head, ActorAppearance.stripSlotPrefix(resolved.head()));
        setSlotModelId(ItemModelSlot.Body, ActorAppearance.stripSlotPrefix(resolved.body()));
        setSlotModelId(ItemModelSlot.Hands, ActorAppearance.stripSlotPrefix(resolved.hands()));
        setSlotModelId(ItemModelSlot.Legs, ActorAppearance.stripSlotPrefix(resolved.legs()));
        setSlotModelId(ItemModelSlot.Feet, ActorAppearance.stripSlotPrefix(resolved.feet()));
        setSlotModelId(ItemModelSlot.Main, ActorAppearance.stripSlotPrefix(resolved.mainWeapon()));
        setSlotModelId(ItemModelSlot.Sub, ActorAppearance.stripSlotPrefix(resolved.subShield()));
        setSlotModelId(ItemModelSlot.Range, ActorAppearance.stripSlotPrefix(resolved.ranged()));
        sanitizeSlotsForRace(race);
    }

    ActorAppearance buildAppearance() {
        ActorLookType lookType = selectedRace.isChocobo() ? ActorLookType.CHOCOBO : ActorLookType.EQUIPPED;
        return new ActorAppearance(
                lookType,
                selectedRace.index,
                slotModelIds.getOrDefault(ItemModelSlot.Face, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Head, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Body, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Hands, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Legs, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Feet, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Main, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Sub, 0),
                slotModelIds.getOrDefault(ItemModelSlot.Range, 0),
                0,
                selectedSize,
                0,
                0,
                0
        );
    }

    int activeHiddenWeaponMask() {
        return showHiddenWeaponSlots ? 0 : SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK;
    }

    void setSlotModelId(ItemModelSlot slot, int modelId) {
        int clamped = Math.clamp(modelId, 0, 0x0FFF);
        slotModelIds.put(slot, clamped);
        slotDirectInputs.get(slot).set(clamped);
    }

    private void sanitizeSlotsForRace(RaceGenderConfig race) {
        if (race.isChocobo()) {
            setSlotModelId(ItemModelSlot.Face, 0);
        }
        if (race.isNpcRace()) {
            setSlotModelId(ItemModelSlot.Main, 0);
            setSlotModelId(ItemModelSlot.Sub, 0);
            setSlotModelId(ItemModelSlot.Range, 0);
        }
    }

    private void captureAnimationSettings(AuthenticLocomotionController controller) {
        savedOverrideMode = controller.getOverrideMode();
        savedOverrideState = controller.getOverrideState();
        savedOverrideClipId = controller.getOverrideClip() != null ? controller.getOverrideClip().clipId() : null;
        savedPaused = controller.isOverridePaused();
        savedLooping = controller.isOverrideLooping();
        savedPlaybackSpeed = controller.getOverridePlaybackSpeed();
        savedCancelOnMove = controller.isCancelOverrideOnMove();
    }

    private void applySavedAnimationSettings(AuthenticLocomotionController controller) {
        controller.setOverrideLooping(savedLooping);
        controller.setOverridePlaybackSpeed(savedPlaybackSpeed);
        controller.setCancelOverrideOnMove(savedCancelOnMove);
        switch (savedOverrideMode) {
            case AUTO -> controller.clearOverride();
            case STATE -> controller.setOverrideStateImmediate(savedOverrideState);
            case T_POSE -> controller.setOverrideTPose();
            case CLIP -> {
                if (savedOverrideClipId != null && !controller.setOverrideClip(savedOverrideClipId)) {
                    controller.clearOverride();
                }
            }
        }
        controller.setOverridePaused(savedPaused);
    }

    static boolean isWeaponSlot(ItemModelSlot slot) {
        return slot == ItemModelSlot.Main || slot == ItemModelSlot.Sub || slot == ItemModelSlot.Range;
    }

    static boolean slotUsesNoneLabel(ItemModelSlot slot) {
        return slot == ItemModelSlot.Head || isWeaponSlot(slot);
    }

    static boolean isSlotDisabledForRace(RaceGenderConfig race, ItemModelSlot slot) {
        if (race == null || slot == null) {
            return true;
        }
        if (race.isChocobo() && slot == ItemModelSlot.Face) {
            return true;
        }
        return race.isNpcRace() && isWeaponSlot(slot);
    }

    /**
     * Steps {@code currentId} forward ({@code delta > 0}) or backward ({@code delta < 0}) through the
     * sorted {@code populatedIds} list, optionally including {@code 0} (None) for weapon slots.
     */
    static int stepPopulatedId(List<Integer> populatedIds, int currentId, int delta, boolean allowZero) {
        if (delta == 0) {
            return currentId;
        }
        if (populatedIds == null || populatedIds.isEmpty()) {
            return Math.max(0, currentId + (delta > 0 ? 1 : -1));
        }

        // Build effective stepping sequence with optional leading 0 for weapons
        boolean prependZero = allowZero && populatedIds.getFirst() != 0;
        int totalSize = populatedIds.size() + (prependZero ? 1 : 0);

        if (delta > 0) {
            for (int i = 0; i < totalSize; i++) {
                int val = (prependZero && i == 0) ? 0 : populatedIds.get(prependZero ? i - 1 : i);
                if (val > currentId) {
                    return val;
                }
            }
            return prependZero ? 0 : populatedIds.getFirst();
        } else {
            for (int i = totalSize - 1; i >= 0; i--) {
                int val = (prependZero && i == 0) ? 0 : populatedIds.get(prependZero ? i - 1 : i);
                if (val < currentId) {
                    return val;
                }
            }
            return populatedIds.getLast();
        }
    }

    static boolean matchesClipFilter(AnimationClipEntry entry, String filter, ClipFilterGroup group) {
        if (entry == null) {
            return false;
        }
        if (group != null) {
            boolean categoryOk = switch (group) {
                case ALL, ALL_RAW -> true;
                case LOCOMOTION -> entry.category() == ClipCategory.LOCOMOTION;
                case SIT_REST -> entry.category() == ClipCategory.SIT_REST;
                case EMOTES -> entry.category() == ClipCategory.EMOTE;
            };
            if (!categoryOk) {
                return false;
            }
        }
        if (filter == null || filter.isBlank()) {
            return true;
        }
        String needle = filter.trim().toLowerCase(Locale.ROOT);
        return entry.clipId().toLowerCase(Locale.ROOT).contains(needle)
                || entry.displayName().toLowerCase(Locale.ROOT).contains(needle);
    }

    /**
     * Cancels any in-flight asynchronous loads and shuts down the background loader thread.
     * Safe to call multiple times (for example from {@code InGameState.onExit()}).
     */
    public void dispose() {
        if (disposed.compareAndSet(false, true)) {
            swapGen.incrementAndGet();
            indexGen.incrementAndGet();
            emoteGen.incrementAndGet();
            pendingSwap = false;
            loadingEmotes = false;
            indexingSlots = false;
            backgroundExecutor.shutdownNow();
        }
    }

    @Override
    public void close() {
        dispose();
    }
}

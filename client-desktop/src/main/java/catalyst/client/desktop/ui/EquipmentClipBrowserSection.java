package catalyst.client.desktop.ui;

import catalyst.dat.tables.RaceGenderConfig;
import catalyst.client.engine.animation.AnimationClipEntry;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.animation.AnimationController;
import catalyst.client.engine.character.CharacterAssetCache;
import catalyst.client.engine.animation.ClipCategory;
import catalyst.client.engine.animation.AnimationOverrideMode;
import imgui.ImGui;
import imgui.type.ImInt;
import imgui.type.ImString;

import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Package-private retail race emote loader and filterable animation clip browser
 * extracted from {@link EquipmentDebugAnimationSection}.
 */
final class EquipmentClipBrowserSection {

    private static final String[] CLIP_GROUP_NAMES = {"ALL", "LOCOMOTION", "SIT_REST", "EMOTES", "ALL_RAW"};

    private RaceGenderConfig emoteTargetRace = null;
    private boolean loadingEmotes = false;
    private final ImString clipSearchFilter = new ImString("", 64);
    private final ImInt clipGroupIndex = new ImInt(0);

    void clearLoadingState() {
        loadingEmotes = false;
    }

    void clearTargetAndLoading() {
        loadingEmotes = false;
        emoteTargetRace = null;
    }

    void updateEmoteTargetForSwap(RaceGenderConfig raceForSwap) {
        emoteTargetRace = raceForSwap.isPlayableRace() ? raceForSwap : null;
    }

    void ensureRaceEmotesLoadedIfPlayable(
            boolean pendingSwap,
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            CharacterInstance currentInstance
    ) {
        if (pendingSwap || ffxiRoot == null || assetCache == null
                || race == null || !race.isPlayableRace() || currentInstance == null) {
            return;
        }
        if (race == emoteTargetRace) {
            return;
        }
        emoteTargetRace = race;
        loadRaceEmotesAsync(asyncLoader, ffxiRoot, assetCache, race, currentInstance);
    }

    void renderEmotesAndClips(
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig selectedRace,
            CharacterInstance currentInstance,
            AnimationController controller,
            AnimationOverrideMode activeMode,
            String[] clipGroupLabels,
            Consumer<AnimationController> onClipSelected
    ) {
        renderEmoteReloadRow(asyncLoader, ffxiRoot, assetCache, selectedRace, currentInstance, controller);
        renderClipBrowser(controller, activeMode, clipGroupLabels, onClipSelected);
    }

    private void renderEmoteReloadRow(
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig selectedRace,
            CharacterInstance currentInstance,
            AnimationController controller
    ) {
        if (!selectedRace.isPlayableRace()) {
            ImGui.textDisabled("Emote DATs apply to playable races ("
                    + controller.getAvailableClips().size() + " base clips)");
            return;
        }
        if (loadingEmotes) {
            ImGui.textDisabled("Loading retail emote DATs for " + selectedRace.name() + "...");
            return;
        }
        boolean hasEmotes = assetCache != null && ffxiRoot != null
                && assetCache.hasLoadedRaceEmotes(ffxiRoot, selectedRace);
        if (ImGui.button(hasEmotes ? "Reload Race Emotes" : "Load Race Emotes")) {
            loadRaceEmotesAsync(asyncLoader, ffxiRoot, assetCache, selectedRace, currentInstance);
        }
        ImGui.sameLine();
        ImGui.textDisabled(hasEmotes
                ? "Emotes loaded (" + controller.getAvailableClips().size() + " clips)"
                : "Click to load retail emotes");
    }

    private void renderClipBrowser(
            AnimationController controller,
            AnimationOverrideMode activeMode,
            String[] clipGroupLabels,
            Consumer<AnimationController> onClipSelected
    ) {
        ImGui.setNextItemWidth(160.0f);
        ImGui.combo("Group", clipGroupIndex, clipGroupLabels);
        ImGui.sameLine();
        ImGui.setNextItemWidth(-1.0f);
        ImGui.inputTextWithHint("##clipSearch", "Search emotes / raw IDs...", clipSearchFilter);

        int clampedIdx = Math.clamp(clipGroupIndex.get(), 0, CLIP_GROUP_NAMES.length - 1);
        String groupName = CLIP_GROUP_NAMES[clampedIdx];
        boolean rawMode = "ALL_RAW".equals(groupName);
        String search = clipSearchFilter.get();
        AnimationClipEntry activeClip = controller.getOverrideClip();

        if (!ImGui.beginChild("##ClipBrowser", 0.0f, 180.0f, true)) {
            return;
        }
        int shown = renderFilteredClips(controller, activeMode, activeClip, search, groupName, rawMode, onClipSelected);
        if (shown == 0) {
            ImGui.textDisabled("No matching clips.");
        }
        ImGui.endChild();
    }

    private int renderFilteredClips(
            AnimationController controller,
            AnimationOverrideMode activeMode,
            AnimationClipEntry activeClip,
            String search,
            String groupName,
            boolean rawMode,
            Consumer<AnimationController> onClipSelected
    ) {
        int shown = 0;
        for (AnimationClipEntry entry : controller.getAvailableClips()) {
            if (!matchesClipFilterByName(entry, search, groupName)) {
                continue;
            }
            shown++;
            boolean selected = activeMode == AnimationOverrideMode.CLIP
                    && activeClip != null
                    && activeClip.clipId().equals(entry.clipId());
            String label = rawMode
                    ? String.format("%-8s  %s  (%.2fs)##clip_%s",
                            entry.clipId(), entry.displayName(), entry.durationSeconds(), entry.clipId())
                    : String.format("%s [%s]  (%.2fs)##clip_%s",
                            entry.displayName(), entry.clipId(), entry.durationSeconds(), entry.clipId());
            if (ImGui.selectable(label, selected)) {
                controller.setOverrideClip(entry);
                onClipSelected.accept(controller);
            }
        }
        return shown;
    }

    private void loadRaceEmotesAsync(
            EquipmentDebugAsyncLoader asyncLoader,
            Path ffxiRoot,
            CharacterAssetCache assetCache,
            RaceGenderConfig race,
            CharacterInstance currentInstance
    ) {
        if (asyncLoader.isDisposed() || ffxiRoot == null || assetCache == null
                || race == null || !race.isPlayableRace()) {
            return;
        }
        loadingEmotes = true;
        boolean submitted = asyncLoader.requestRaceEmotes(
                ffxiRoot,
                assetCache,
                race,
                emotes -> {
                    loadingEmotes = false;
                    if (currentInstance != null && !emotes.isEmpty()) {
                        currentInstance.getLocomotion().setExtraAnimations(emotes);
                    }
                },
                ignored -> loadingEmotes = false
        );
        if (!submitted) {
            loadingEmotes = false;
        }
    }

    static boolean matchesClipFilterByName(AnimationClipEntry entry, String filter, String groupName) {
        if (entry == null) {
            return false;
        }
        if (groupName != null && !matchesCategory(entry.category(), groupName)) {
            return false;
        }
        if (filter == null || filter.isBlank()) {
            return true;
        }
        String needle = filter.trim().toLowerCase(Locale.ROOT);
        return entry.clipId().toLowerCase(Locale.ROOT).contains(needle)
                || entry.displayName().toLowerCase(Locale.ROOT).contains(needle);
    }

    private static boolean matchesCategory(ClipCategory category, String groupName) {
        return switch (groupName) {
            case "LOCOMOTION" -> category == ClipCategory.LOCOMOTION;
            case "SIT_REST" -> category == ClipCategory.SIT_REST;
            case "EMOTES" -> category == ClipCategory.EMOTE;
            default -> true;
        };
    }
}

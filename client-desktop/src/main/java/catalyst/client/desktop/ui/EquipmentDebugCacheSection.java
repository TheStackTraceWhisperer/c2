package catalyst.client.desktop.ui;

import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.CharacterAssetCache;
import imgui.ImGui;
import imgui.type.ImBoolean;

/**
 * Package-private cache eviction and model lifecycle section for {@link EquipmentDebugPanel}.
 */
final class EquipmentDebugCacheSection {

    private String lastCacheAction = null;
    private boolean autoEvictOnSwap = false;

    boolean isAutoEvictOnSwap() {
        return autoEvictOnSwap;
    }

    boolean render(
            CharacterAssetCache assetCache,
            CharacterInstance currentInstance,
            Runnable resetDefaultsCallback,
            Runnable unloadCallback
    ) {
        boolean needsSwap = false;
        if (ImGui.button("Unload Local Model")) {
            unloadCallback.run();
            lastCacheAction = "Unloaded local character visual model";
        }
        ImGui.sameLine();
        if (ImGui.button("Reload Current")) {
            needsSwap = true;
            lastCacheAction = "Queued reload of current appearance";
        }
        ImGui.sameLine();
        if (ImGui.button("Reset to Character Defaults")) {
            resetDefaultsCallback.run();
            if (currentInstance != null) {
                currentInstance.getLocomotion().clearOverride();
            }
            needsSwap = true;
            lastCacheAction = "Reset to character default appearance";
        }
        renderCacheStats(assetCache);
        if (lastCacheAction != null) {
            ImGui.textDisabled(lastCacheAction);
        }
        return needsSwap;
    }

    private void renderCacheStats(CharacterAssetCache assetCache) {
        if (assetCache == null) {
            return;
        }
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
}

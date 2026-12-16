package catalyst.client.engine.character;

import catalyst.domain.character.ActorAppearance;
import catalyst.dat.model.SkeletonMeshOcclusion;
import catalyst.dat.tables.RaceGenderConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CharacterModelLoaderActorTest {

    @Test
    @DisplayName("AppearanceCacheKey deduplicates identical actors differing only in animationSub, entityFlags, or namePrefix")
    void testAppearanceCacheKeyDeduplication() {
        ActorAppearance guardA = ActorAppearance.fromRawNpcLook(
                "equipped", 3, 8,
                4124, 8220, 12316, 16412, 20508, 24576, 28672, 0,
                0, 1, 27, 32
        );
        ActorAppearance guardB = ActorAppearance.fromRawNpcLook(
                "equipped", 3, 8,
                4124, 8220, 12316, 16412, 20508, 24576, 28672, 0,
                0, 4, 4194331, 0
        );
        ActorAppearance guardDifferentFace = ActorAppearance.fromRawNpcLook(
                "equipped", 3, 0,
                4124, 8220, 12316, 16412, 20508, 24576, 28672, 0,
                0, 1, 27, 32
        );

        var keyA = CharacterAssetCache.AppearanceCacheKey.from(guardA);
        var keyB = CharacterAssetCache.AppearanceCacheKey.from(guardB);
        var keyDifferentFace = CharacterAssetCache.AppearanceCacheKey.from(guardDifferentFace);

        assertEquals(keyA, keyB, "Identical equipment/race/face with differing animationSub/entityFlags/namePrefix must share cache key");
        assertEquals(keyA.hashCode(), keyB.hashCode());
        assertNotEquals(keyA, keyDifferentFace, "Different face must produce distinct cache key");

        ActorAppearance stdA = ActorAppearance.fromRawNpcLook(
                "standard", 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0,
                78, 0, 27, 32
        );
        ActorAppearance stdB = ActorAppearance.fromRawNpcLook(
                "standard", 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0,
                78, 2, 2075, 0
        );
        assertEquals(
                CharacterAssetCache.AppearanceCacheKey.from(stdA),
                CharacterAssetCache.AppearanceCacheKey.from(stdB),
                "Identical standard model with differing animationSub/entityFlags/namePrefix must share cache key"
        );

        assertEquals(
                CharacterAssetCache.AppearanceCacheKey.from(null),
                CharacterAssetCache.AppearanceCacheKey.from(ActorAppearance.NONE),
                "null and NONE appearances must normalize identically"
        );
        assertEquals(
                CharacterAssetCache.AppearanceCacheKey.from(ActorAppearance.NONE),
                CharacterAssetCache.AppearanceCacheKey.from(ActorAppearance.forPlayer(1, 0, 1)),
                "NONE appearance must normalize to HumeM default"
        );
    }

    @Test
    @DisplayName("AppearanceCacheKey distinguishes hiddenWeaponMask overrides and defaults to DEFAULT_HIDDEN_WEAPON_MASK")
    void testAppearanceCacheKeyWeaponMask() {
        ActorAppearance archer = ActorAppearance.forPlayer(1, 0, 1);
        var defaultKey = CharacterAssetCache.AppearanceCacheKey.from(archer);
        var explicitDefaultKey = CharacterAssetCache.AppearanceCacheKey.from(archer, SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK);
        var showAllWeaponsKey = CharacterAssetCache.AppearanceCacheKey.from(archer, 0);

        assertEquals(defaultKey, explicitDefaultKey);
        assertEquals(SkeletonMeshOcclusion.DEFAULT_HIDDEN_WEAPON_MASK, defaultKey.hiddenWeaponMask());
        assertEquals(0, showAllWeaponsKey.hiddenWeaponMask());
        assertNotEquals(defaultKey, showAllWeaponsKey, "Showing hidden weapon slots (mask 0) must use a distinct cache entry");
    }

    @Test
    @DisplayName("CharacterAssetCache stats, eviction, and non-playable emote guards work cleanly on empty cache")
    void testCacheStatsAndEmoteGuards() throws Exception {
        try (CharacterAssetCache cache = new CharacterAssetCache()) {
            CharacterAssetCache.CacheStats stats = cache.getStats();
            assertEquals(0, stats.cpuEntries());
            assertEquals(0, stats.gpuEntries());
            assertEquals(0, stats.pinnedGpuEntries());
            assertEquals(0, stats.evictableGpuEntries());
            assertEquals(0, stats.totalActiveRefs());
            assertEquals(0, stats.totalMeshBuffers());
            assertEquals(0, stats.totalAtlasTextures());

            assertFalse(cache.hasLoadedRaceEmotes(null, RaceGenderConfig.HumeM));
            assertFalse(cache.hasLoadedRaceEmotes(Path.of("/tmp"), RaceGenderConfig.Chocobo));
            assertTrue(cache.getOrLoadRaceEmotes(null, RaceGenderConfig.HumeM).isEmpty());
            assertTrue(cache.getOrLoadRaceEmotes(Path.of("/tmp"), RaceGenderConfig.Chocobo).isEmpty());
            assertTrue(cache.getOrLoadRaceEmotes(Path.of("/tmp"), RaceGenderConfig.HumeChildM).isEmpty());

            assertEquals(0, cache.evictUnusedGpuAssets());
            assertEquals(0, cache.evictUnusedAssets());
        }
    }

    @Test
    @DisplayName("ALL_WEAPONS_MASK hides weapon submeshes so bounds/floor height stay invariant")
    void testAllWeaponsMaskKeepsBodyOnlyForBounds() {
        assertEquals(0x3FF, SkeletonMeshOcclusion.ALL_WEAPONS_MASK);
        // Weapon masks cover wep0..wep9 (bits 0..9)
        for (int bit = 0; bit <= 9; bit++) {
            assertTrue((SkeletonMeshOcclusion.ALL_WEAPONS_MASK & (1 << bit)) != 0);
        }
    }
}

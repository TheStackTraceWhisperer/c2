package com.ffxi.viewer;

import com.example.zone.dto.ActorAppearance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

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
}

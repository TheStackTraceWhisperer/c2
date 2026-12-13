package com.ffxi.viewer;

import com.ffxi.model.JointAnimation;
import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.ClipCategory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Package-private catalog of known retail FFXI animation clip metadata and
 * multi-region ({@code *0}..{@code *6}) clip pairing logic.
 */
final class LocomotionClipCatalog {

    static final int MAX_REGIONS = 7;

    record ClipMeta(String displayName, ClipCategory category) {
    }

    private record ParsedClipKey(String baseId, int region) {
    }

    private static final Map<String, ClipMeta> KNOWN_CLIP_META = buildKnownClipMeta();

    private LocomotionClipCatalog() {
    }

    static ClipMeta lookupMeta(String clipId) {
        if (clipId == null) {
            return null;
        }
        return KNOWN_CLIP_META.get(clipId.toLowerCase(Locale.ROOT));
    }

    static String resolveDisplayName(String clipId) {
        ClipMeta meta = lookupMeta(clipId);
        return meta != null ? meta.displayName() : clipId.toUpperCase(Locale.ROOT);
    }

    static ClipCategory resolveCategory(String clipId) {
        ClipMeta meta = lookupMeta(clipId);
        return meta != null ? meta.category() : inferCategory(clipId);
    }

    static ClipCategory inferCategory(String clipId) {
        if (clipId == null) {
            return ClipCategory.OTHER;
        }
        if (clipId.startsWith("si") || clipId.startsWith("rx") || clipId.startsWith("ce")) {
            return ClipCategory.SIT_REST;
        }
        if (clipId.startsWith("jb") || clipId.startsWith("xe") || clipId.startsWith("ye") || clipId.startsWith("dc")) {
            return ClipCategory.EMOTE;
        }
        return ClipCategory.OTHER;
    }

    static List<AnimationClipEntry> buildAvailableClips(
            List<SkeletonAnimationResource> baseSlot0,
            List<SkeletonAnimationResource> baseSlot1,
            List<SkeletonAnimationResource> extraAnimations
    ) {
        Map<String, Map<Integer, SkeletonAnimationResource>> byBase = indexByBase(baseSlot0, baseSlot1, extraAnimations);
        List<AnimationClipEntry> entries = new ArrayList<>(byBase.size());
        for (Map.Entry<String, Map<Integer, SkeletonAnimationResource>> e : byBase.entrySet()) {
            String clipId = e.getKey();
            Map<Integer, SkeletonAnimationResource> regions = e.getValue();
            String displayName = resolveDisplayName(clipId);
            ClipCategory category = resolveCategory(clipId);
            SkeletonAnimationResource lower = regions.get(0);
            SkeletonAnimationResource upper = regions.get(1);
            float duration = computeMaxDuration(regions.values());
            entries.add(new AnimationClipEntry(clipId, displayName, category, lower, upper, duration, regions));
        }
        return Collections.unmodifiableList(entries);
    }

    static Map<String, Map<Integer, SkeletonAnimationResource>> indexByBase(
            List<SkeletonAnimationResource> baseSlot0,
            List<SkeletonAnimationResource> baseSlot1,
            List<SkeletonAnimationResource> extraAnimations
    ) {
        Map<String, Map<Integer, SkeletonAnimationResource>> byBase = new LinkedHashMap<>();
        ingestClips(baseSlot0, byBase);
        ingestClips(baseSlot1, byBase);
        ingestClips(extraAnimations, byBase);
        Map<String, Map<Integer, SkeletonAnimationResource>> frozen = new LinkedHashMap<>(byBase.size());
        for (Map.Entry<String, Map<Integer, SkeletonAnimationResource>> e : byBase.entrySet()) {
            frozen.put(e.getKey(), Collections.unmodifiableMap(new TreeMap<>(e.getValue())));
        }
        return Collections.unmodifiableMap(frozen);
    }

    private static void ingestClips(
            List<SkeletonAnimationResource> anims,
            Map<String, Map<Integer, SkeletonAnimationResource>> byBase
    ) {
        if (anims == null) {
            return;
        }
        for (SkeletonAnimationResource anim : anims) {
            ingestSingleClip(anim, byBase);
        }
    }

    private static void ingestSingleClip(
            SkeletonAnimationResource anim,
            Map<String, Map<Integer, SkeletonAnimationResource>> byBase
    ) {
        if (anim == null || anim.sectionId() == null) {
            return;
        }
        String id = anim.sectionId().trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) {
            return;
        }
        ParsedClipKey key = parseClipKey(id);
        Map<Integer, SkeletonAnimationResource> regions = byBase.computeIfAbsent(key.baseId(), ignored -> new TreeMap<>());
        regions.putIfAbsent(key.region(), anim);
    }

    private static ParsedClipKey parseClipKey(String id) {
        if (id.length() >= 2) {
            char last = id.charAt(id.length() - 1);
            if (last >= '0' && last <= '6' && (id.length() >= 4 || !KNOWN_CLIP_META.containsKey(id))) {
                return new ParsedClipKey(id.substring(0, id.length() - 1), last - '0');
            }
        }
        return new ParsedClipKey(id, 0);
    }

    static float computeMaxDuration(Collection<SkeletonAnimationResource> animations) {
        float maxDuration = 0.0f;
        if (animations == null) {
            return maxDuration;
        }
        for (SkeletonAnimationResource anim : animations) {
            maxDuration = Math.max(maxDuration, computeSingleDuration(anim));
        }
        return maxDuration;
    }

    static float computeSingleDuration(SkeletonAnimationResource anim) {
        if (anim == null || anim.keyFrameDuration() <= 0.0f) {
            return 0.0f;
        }
        int maxFrames = resolveFrameCount(anim);
        if (maxFrames <= 1) {
            return 0.0f;
        }
        return (float) ((maxFrames - 1) / (30.0 * anim.keyFrameDuration()));
    }

    static int resolveFrameCount(SkeletonAnimationResource anim) {
        int maxFrames = anim.frameCount();
        for (JointAnimation ja : anim.jointAnimations()) {
            if (ja != null && ja.frames().size() > maxFrames) {
                maxFrames = ja.frames().size();
            }
        }
        return maxFrames;
    }

    private static Map<String, ClipMeta> buildKnownClipMeta() {
        Map<String, ClipMeta> m = new LinkedHashMap<>();
        addLocomotionMeta(m);
        addSitRestMeta(m);
        addEmoteMeta(m);
        return Collections.unmodifiableMap(m);
    }

    private static void addLocomotionMeta(Map<String, ClipMeta> m) {
        m.put("idl", new ClipMeta("Idle", ClipCategory.LOCOMOTION));
        m.put("wlk", new ClipMeta("Walk", ClipCategory.LOCOMOTION));
        m.put("run", new ClipMeta("Run", ClipCategory.LOCOMOTION));
        m.put("mvb", new ClipMeta("Walk Backward", ClipCategory.LOCOMOTION));
        m.put("mvl", new ClipMeta("Strafe Left", ClipCategory.LOCOMOTION));
        m.put("mvr", new ClipMeta("Strafe Right", ClipCategory.LOCOMOTION));
        m.put("jmp", new ClipMeta("Jump", ClipCategory.LOCOMOTION));
        m.put("ded", new ClipMeta("KO / Dead", ClipCategory.LOCOMOTION));
        m.put("cor", new ClipMeta("Corpse", ClipCategory.LOCOMOTION));
        m.put("std", new ClipMeta("Raise / Stand Up", ClipCategory.LOCOMOTION));
        m.put("btl", new ClipMeta("Battle Stance", ClipCategory.LOCOMOTION));
        m.put("ina", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("inb", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("inc", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("ind", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("in0", new ClipMeta("Draw Weapon", ClipCategory.LOCOMOTION));
        m.put("ota", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otb", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otc", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("otd", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("ot0", new ClipMeta("Sheathe Weapon", ClipCategory.LOCOMOTION));
        m.put("at0", new ClipMeta("Attack 1", ClipCategory.LOCOMOTION));
        m.put("at1", new ClipMeta("Attack 2", ClipCategory.LOCOMOTION));
        m.put("at2", new ClipMeta("Attack 3", ClipCategory.LOCOMOTION));
        m.put("dfi", new ClipMeta("Hit Flinch (Front)", ClipCategory.LOCOMOTION));
        m.put("dbi", new ClipMeta("Hit Flinch (Back)", ClipCategory.LOCOMOTION));
        m.put("cm0", new ClipMeta("Job Ability 1", ClipCategory.EMOTE));
        m.put("cm1", new ClipMeta("Job Ability 2", ClipCategory.EMOTE));
    }

    private static void addSitRestMeta(Map<String, ClipMeta> m) {
        m.put("si0", new ClipMeta("Sit Down", ClipCategory.SIT_REST));
        m.put("si1", new ClipMeta("Sitting", ClipCategory.SIT_REST));
        m.put("si2", new ClipMeta("Stand Up (Sit)", ClipCategory.SIT_REST));
        m.put("rx0", new ClipMeta("Rest / Heal Start", ClipCategory.SIT_REST));
        m.put("rx1", new ClipMeta("Resting / Healing", ClipCategory.SIT_REST));
        m.put("rx2", new ClipMeta("Stand Up (Rest)", ClipCategory.SIT_REST));
        m.put("ce0", new ClipMeta("Sit Chair 1", ClipCategory.SIT_REST));
        m.put("ce1", new ClipMeta("Sit Chair 2", ClipCategory.SIT_REST));
        m.put("ce2", new ClipMeta("Sit Chair 3", ClipCategory.SIT_REST));
        m.put("ce3", new ClipMeta("Sit Chair 4", ClipCategory.SIT_REST));
        m.put("ce4", new ClipMeta("Sit Chair 5", ClipCategory.SIT_REST));
        m.put("ce5", new ClipMeta("Sit Chair 6", ClipCategory.SIT_REST));
        m.put("ce6", new ClipMeta("Sit Chair 7", ClipCategory.SIT_REST));
    }

    private static void addEmoteMeta(Map<String, ClipMeta> m) {
        m.put("bow", new ClipMeta("Bow", ClipCategory.EMOTE));
        m.put("wav", new ClipMeta("Wave", ClipCategory.EMOTE));
        m.put("che", new ClipMeta("Cheer", ClipCategory.EMOTE));
        m.put("clp", new ClipMeta("Clap", ClipCategory.EMOTE));
        m.put("dc0", new ClipMeta("Dance 1", ClipCategory.EMOTE));
        m.put("dc1", new ClipMeta("Dance 2", ClipCategory.EMOTE));
        m.put("dc2", new ClipMeta("Dance 3", ClipCategory.EMOTE));
        m.put("dc3", new ClipMeta("Dance 4", ClipCategory.EMOTE));
        m.put("lau", new ClipMeta("Laugh", ClipCategory.EMOTE));
        m.put("sl1", new ClipMeta("Salute (San d'Oria)", ClipCategory.EMOTE));
        m.put("sl2", new ClipMeta("Salute (Bastok)", ClipCategory.EMOTE));
        m.put("sl3", new ClipMeta("Salute (Windurst)", ClipCategory.EMOTE));
        m.put("kne", new ClipMeta("Kneel", ClipCategory.EMOTE));
        m.put("poi", new ClipMeta("Point", ClipCategory.EMOTE));
        m.put("wee", new ClipMeta("Cry / Weep", ClipCategory.EMOTE));
        m.put("nod", new ClipMeta("Nod / Yes", ClipCategory.EMOTE));
        m.put("den", new ClipMeta("Deny / No", ClipCategory.EMOTE));
        m.put("wel", new ClipMeta("Welcome", ClipCategory.EMOTE));
        m.put("gla", new ClipMeta("Glare / Smile", ClipCategory.EMOTE));
        m.put("pok", new ClipMeta("Poke", ClipCategory.EMOTE));
        m.put("sta", new ClipMeta("Stagger", ClipCategory.EMOTE));
        m.put("sur", new ClipMeta("Surprised", ClipCategory.EMOTE));
        m.put("cmf", new ClipMeta("Comfort", ClipCategory.EMOTE));
        m.put("sig", new ClipMeta("Sigh", ClipCategory.EMOTE));
        m.put("why", new ClipMeta("Huh / Why", ClipCategory.EMOTE));
        m.put("blu", new ClipMeta("Blush", ClipCategory.EMOTE));
        m.put("ang", new ClipMeta("Angry", ClipCategory.EMOTE));
        m.put("ups", new ClipMeta("Upset", ClipCategory.EMOTE));
        m.put("pan", new ClipMeta("Panic", ClipCategory.EMOTE));
        m.put("thk", new ClipMeta("Think", ClipCategory.EMOTE));
        m.put("gut", new ClipMeta("Hurray / Guts", ClipCategory.EMOTE));
        m.put("fum", new ClipMeta("Fume", ClipCategory.EMOTE));
        m.put("def", new ClipMeta("Doze / Defeat", ClipCategory.EMOTE));
        m.put("dig", new ClipMeta("Dig", ClipCategory.EMOTE));
        m.put("mow", new ClipMeta("Mow", ClipCategory.EMOTE));
        m.put("tos", new ClipMeta("Toss", ClipCategory.EMOTE));
        m.put("bel", new ClipMeta("Bell", ClipCategory.EMOTE));
        m.put("rs0", new ClipMeta("Rally / Raise", ClipCategory.EMOTE));
        m.put("rh0", new ClipMeta("Rally / Raise", ClipCategory.EMOTE));
    }
}

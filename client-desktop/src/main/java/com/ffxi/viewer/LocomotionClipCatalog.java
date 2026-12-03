package com.ffxi.viewer;

import com.ffxi.model.SkeletonAnimationResource;
import com.ffxi.viewer.AuthenticLocomotionController.AnimationClipEntry;
import com.ffxi.viewer.AuthenticLocomotionController.ClipCategory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Package-private catalog of known retail FFXI animation clip metadata and
 * {@code *0}/{@code *1} lower/upper-body clip pairing logic.
 */
final class LocomotionClipCatalog {

    record ClipMeta(String displayName, ClipCategory category) {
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
        Map<String, ClipAccumulator> byBase = new LinkedHashMap<>();
        ingestClips(baseSlot0, byBase);
        ingestClips(baseSlot1, byBase);
        ingestClips(extraAnimations, byBase);

        List<AnimationClipEntry> entries = new ArrayList<>(byBase.size());
        for (Map.Entry<String, ClipAccumulator> e : byBase.entrySet()) {
            String clipId = e.getKey();
            ClipAccumulator acc = e.getValue();
            ClipMeta meta = KNOWN_CLIP_META.get(clipId);
            String displayName = meta != null ? meta.displayName() : clipId.toUpperCase(Locale.ROOT);
            ClipCategory category = meta != null ? meta.category() : inferCategory(clipId);
            float duration = AuthenticLocomotionController.computeClipDuration(acc.lower, acc.upper);
            entries.add(new AnimationClipEntry(clipId, displayName, category, acc.lower, acc.upper, duration));
        }
        return Collections.unmodifiableList(entries);
    }

    private static void ingestClips(
            List<SkeletonAnimationResource> anims,
            Map<String, ClipAccumulator> byBase
    ) {
        if (anims == null) {
            return;
        }
        for (SkeletonAnimationResource anim : anims) {
            if (anim == null || anim.sectionId() == null) {
                continue;
            }
            String id = anim.sectionId().trim().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) {
                continue;
            }
            if (id.length() >= 2 && (id.endsWith("0") || id.endsWith("1"))) {
                String base = id.substring(0, id.length() - 1);
                ClipAccumulator acc = byBase.computeIfAbsent(base, ignored -> new ClipAccumulator());
                if (id.endsWith("0")) {
                    if (acc.lower == null) {
                        acc.lower = anim;
                    }
                } else {
                    if (acc.upper == null) {
                        acc.upper = anim;
                    }
                }
            } else {
                ClipAccumulator acc = byBase.computeIfAbsent(id, ignored -> new ClipAccumulator());
                if (acc.lower == null) {
                    acc.lower = anim;
                }
            }
        }
    }

    private static Map<String, ClipMeta> buildKnownClipMeta() {
        Map<String, ClipMeta> m = new LinkedHashMap<>();
        // Locomotion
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
        m.put("cm0", new ClipMeta("Job Ability 1", ClipCategory.EMOTE));
        m.put("cm1", new ClipMeta("Job Ability 2", ClipCategory.EMOTE));
        // Sit & Rest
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
        // Retail Emotes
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
        return Collections.unmodifiableMap(m);
    }

    private static final class ClipAccumulator {
        SkeletonAnimationResource lower;
        SkeletonAnimationResource upper;
    }
}

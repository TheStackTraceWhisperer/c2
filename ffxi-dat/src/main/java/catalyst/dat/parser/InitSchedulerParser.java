package catalyst.dat.parser;


import catalyst.dat.io.SectionType;
import java.util.List;
import java.util.Optional;

/**
 * Parses FFXI {@link SectionType#S07_EffectRoutine} {@code "init"} scheduler chunks from a raw model DAT.
 *
 * <p>Extracts base model redirection ({@code 0x98}), scripted PC/NPC equipment look overrides ({@code 0x8d..0x95}),
 * initial motion selector opcodes ({@code 0x79, 0x8c, 0xa4, 0xa5}), and hidden weapon mesh bits ({@code wep0..wep9})
 * evaluated across {@code 0x3b} scheduler calls up to depth 4 via opcodes {@code 0x75} and {@code 0xa3}.
 */
public final class InitSchedulerParser {

    private InitSchedulerParser() {
    }

    public record ScriptedLook(
            int race,
            int face,
            int head,
            int body,
            int hands,
            int legs,
            int feet,
            int main,
            int sub
    ) {
    }

    public record MotionOp(int opcode, int value) {
    }

    public record InitSchedulerResult(
            Optional<Integer> baseModelId,
            Optional<ScriptedLook> scriptedLook,
            int hiddenWeaponMask,
            List<MotionOp> motionOps
    ) {
        public static final InitSchedulerResult EMPTY =
                new InitSchedulerResult(Optional.empty(), Optional.empty(), 0, List.of());

        public InitSchedulerResult {
            baseModelId = baseModelId != null ? baseModelId : Optional.empty();
            scriptedLook = scriptedLook != null ? scriptedLook : Optional.empty();
            motionOps = motionOps != null ? List.copyOf(motionOps) : List.of();
        }
    }

    /**
     * Parses {@link SectionType#S07_EffectRoutine} chunks from {@code rawDatBytes}.
     */
    public static InitSchedulerResult parse(byte[] rawDatBytes) {
        if (rawDatBytes == null || rawDatBytes.length < 0x10) {
            return InitSchedulerResult.EMPTY;
        }
        List<InitRoutineScanner.RoutineChunk> routineChunks = InitRoutineScanner.collectChunks(rawDatBytes);
        if (routineChunks.isEmpty()) {
            return InitSchedulerResult.EMPTY;
        }

        InitRoutineScanner.InitState state = InitRoutineScanner.scanInitChunks(rawDatBytes, routineChunks);
        int hiddenWeaponMask = InitWeaponOpEvaluator.computeHiddenWeaponMask(rawDatBytes, routineChunks);

        if (state.baseModelId == null && state.scriptedLook == null
                && hiddenWeaponMask == 0 && state.motionOps.isEmpty()) {
            return InitSchedulerResult.EMPTY;
        }

        ScriptedLook look = state.scriptedLook == null ? null : new ScriptedLook(
                state.scriptedLook.race(), state.scriptedLook.face(), state.scriptedLook.head(),
                state.scriptedLook.body(), state.scriptedLook.hands(), state.scriptedLook.legs(),
                state.scriptedLook.feet(), state.scriptedLook.main(), state.scriptedLook.sub()
        );
        List<MotionOp> motionOps = state.motionOps.stream()
                .map(op -> new MotionOp(op.opcode(), op.value()))
                .toList();

        return new InitSchedulerResult(
                Optional.ofNullable(state.baseModelId),
                Optional.ofNullable(look),
                hiddenWeaponMask,
                motionOps
        );
    }
}

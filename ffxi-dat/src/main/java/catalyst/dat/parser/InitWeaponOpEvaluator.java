package catalyst.dat.parser;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Package-private evaluator for hidden weapon mesh opcodes across {@code 0x3b} scheduler calls.
 */
final class InitWeaponOpEvaluator {

    private static final int MAX_CALL_DEPTH = 4;
    private static final int MAX_WEAPON_SLOTS = 10;

    private InitWeaponOpEvaluator() {
    }

    static int computeHiddenWeaponMask(byte[] rawDatBytes, List<InitRoutineScanner.RoutineChunk> chunks) {
        boolean[][] hide = new boolean[MAX_WEAPON_SLOTS][2];
        evaluateWeaponOps(rawDatBytes, chunks, "init", 0, hide);
        int mask = 0;
        for (int n = 0; n < MAX_WEAPON_SLOTS; n++) {
            if (hide[n][0] || hide[n][1]) {
                mask |= (1 << n);
            }
        }
        return mask;
    }

    private static void evaluateWeaponOps(byte[] raw, List<InitRoutineScanner.RoutineChunk> chunks,
                                          String name, int depth, boolean[][] hide) {
        InitRoutineScanner.RoutineChunk target = findChunkByName(chunks, name);
        if (target == null) {
            return;
        }
        int dataStart = target.dataStart();
        int dataEnd = target.dataEnd();
        int at = InitRoutineScanner.readRecordStreamOffset(raw, dataStart, dataEnd);
        if (at < 0) {
            return;
        }
        while (dataStart + at + 2 <= dataEnd) {
            int pos = dataStart + at;
            int op = raw[pos] & 0xFF;
            int len = (raw[pos + 1] & 0xFF) * 4;
            if (op == 0 || len == 0 || pos + len > dataEnd) {
                break;
            }
            processWeaponOp(raw, chunks, pos, op, len, depth, hide);
            at += len;
        }
    }

    private static void processWeaponOp(byte[] raw, List<InitRoutineScanner.RoutineChunk> chunks,
                                        int pos, int op, int len, int depth, boolean[][] hide) {
        if (op == 0x3b && len >= 12 && depth < MAX_CALL_DEPTH) {
            String callee = InitRoutineScanner.normalizeChunkName(
                    new String(raw, pos + 8, 4, StandardCharsets.ISO_8859_1));
            evaluateWeaponOps(raw, chunks, callee, depth + 1, hide);
        } else if ((op == 0x75 || op == 0xa3) && len >= 14) {
            short n = (short) ((raw[pos + 12] & 0xFF) | ((raw[pos + 13] & 0xFF) << 8));
            if (n >= 0 && n < MAX_WEAPON_SLOTS) {
                hide[n][op == 0xa3 ? 1 : 0] = (InitRoutineScanner.u32LE(raw, pos + 8) == 1);
            }
        }
    }

    private static InitRoutineScanner.RoutineChunk findChunkByName(
            List<InitRoutineScanner.RoutineChunk> chunks, String name) {
        for (InitRoutineScanner.RoutineChunk chunk : chunks) {
            if (chunk.name().equals(name)) {
                return chunk;
            }
        }
        return null;
    }
}

package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private scheduler routine chunk collector and {@code init} opcode scanner.
 */
final class InitRoutineScanner {

    record RoutineChunk(String name, int dataStart, int dataEnd) {
    }

    record RawScriptedLook(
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

    record RawMotionOp(int opcode, int value) {
    }

    static final class InitState {
        Integer baseModelId;
        RawScriptedLook scriptedLook;
        final List<RawMotionOp> motionOps = new ArrayList<>();
    }

    private InitRoutineScanner() {
    }

    static List<RoutineChunk> collectChunks(byte[] rawDatBytes) {
        List<SectionHeader> allSections = DatParser.parseSections(new ByteReader(rawDatBytes));
        List<RoutineChunk> routineChunks = new ArrayList<>();
        for (SectionHeader header : allSections) {
            if (header.getSectionType() != SectionType.S07_EffectRoutine) {
                continue;
            }
            int dataStart = header.getDataStartPosition();
            int dataEnd = Math.min(rawDatBytes.length, header.getNextSectionOffset());
            if (dataStart >= 0 && dataEnd > dataStart) {
                routineChunks.add(new RoutineChunk(
                        normalizeChunkName(header.getSectionId()),
                        dataStart,
                        dataEnd
                ));
            }
        }
        return routineChunks;
    }

    static InitState scanInitChunks(byte[] rawDatBytes, List<RoutineChunk> chunks) {
        InitState state = new InitState();
        for (RoutineChunk chunk : chunks) {
            if ("init".equals(chunk.name())) {
                scanInitChunk(rawDatBytes, chunk, state);
            }
        }
        return state;
    }

    private static void scanInitChunk(byte[] rawDatBytes, RoutineChunk chunk, InitState state) {
        int dataStart = chunk.dataStart();
        int dataEnd = chunk.dataEnd();
        int at = readRecordStreamOffset(rawDatBytes, dataStart, dataEnd);
        if (at < 0) {
            return;
        }
        int[] values = new int[9];
        boolean[] hasValue = new boolean[9];
        while (dataStart + at + 2 <= dataEnd) {
            int pos = dataStart + at;
            int op = rawDatBytes[pos] & 0xFF;
            int len = (rawDatBytes[pos + 1] & 0xFF) * 4;
            if (op == 0 || len == 0 || pos + len > dataEnd) {
                break;
            }
            applyInitOpcode(rawDatBytes, pos, op, len, values, hasValue, state);
            at += len;
        }
        if (hasValue[0]) {
            state.scriptedLook = buildScriptedLook(values, hasValue);
        }
    }

    private static void applyInitOpcode(byte[] raw, int pos, int op, int len,
                                        int[] values, boolean[] hasValue, InitState state) {
        boolean hasVal = len >= 12;
        int val = hasVal ? u32LE(raw, pos + 8) : 0;
        if (op >= 0x8d && op <= 0x95) {
            int slot = op - 0x8d;
            hasValue[slot] = hasVal;
            values[slot] = val;
        } else if (op == 0x98) {
            state.baseModelId = hasVal ? (val & 0xFFFF) : null;
        } else if (hasVal && isMotionOp(op)) {
            state.motionOps.add(new RawMotionOp(op, val));
        }
    }

    private static boolean isMotionOp(int op) {
        return op == 0x79 || op == 0x8c || op == 0xa4 || op == 0xa5;
    }

    private static RawScriptedLook buildScriptedLook(int[] values, boolean[] hasValue) {
        return new RawScriptedLook(
                values[0] & 0xFF,
                slotValue(values, hasValue, 1),
                slotValue(values, hasValue, 2),
                slotValue(values, hasValue, 3),
                slotValue(values, hasValue, 4),
                slotValue(values, hasValue, 5),
                slotValue(values, hasValue, 6),
                slotValue(values, hasValue, 7),
                slotValue(values, hasValue, 8)
        );
    }

    private static int slotValue(int[] values, boolean[] hasValue, int slot) {
        return hasValue[slot] ? (values[slot] & 0xFFFF) : 0;
    }

    static int readRecordStreamOffset(byte[] raw, int dataStart, int dataEnd) {
        if (dataEnd - dataStart < 20) {
            return -1;
        }
        long at = u32LE(raw, dataStart + 16) & 0xFFFFFFFFL;
        return at <= (long) (dataEnd - dataStart) ? (int) at : -1;
    }

    static int u32LE(byte[] buf, int offset) {
        return (buf[offset] & 0xFF)
                | ((buf[offset + 1] & 0xFF) << 8)
                | ((buf[offset + 2] & 0xFF) << 16)
                | ((buf[offset + 3] & 0xFF) << 24);
    }

    static String normalizeChunkName(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int end = raw.length();
        while (end > 0) {
            char c = raw.charAt(end - 1);
            if (c == '\0' || c == ' ') {
                end--;
            } else {
                break;
            }
        }
        return raw.substring(0, end);
    }
}

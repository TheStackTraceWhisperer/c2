package catalyst.dat.parser;

import catalyst.dat.io.ByteReader;

/**
 * Package-private parser for particle generator section-2 (initial parameters) opcodes.
 */
final class ParticleGeneratorSec2Parser {

    private ParticleGeneratorSec2Parser() {
    }

    @FunctionalInterface
    interface OpcodeHandler {
        void handle(int opCode, int allocationOffset, int pos, int nextPos);
    }

    static void parse(ByteReader byteReader, int startPos, int sectionEnd, ParticleGenState state) {
        walkOpcodeStream(byteReader, startPos, sectionEnd,
                (opCode, allocationOffset, pos, nextPos) ->
                        applyOpcode(byteReader, opCode, allocationOffset, pos, nextPos, state));
    }

    static void walkOpcodeStream(ByteReader byteReader, int startPos, int sectionEnd, OpcodeHandler handler) {
        int pos = startPos;
        while (pos + 4 <= sectionEnd) {
            byteReader.setPosition(pos);
            int opCodeConfig = byteReader.next32();
            int opCode = opCodeConfig & 0xFF;
            int opCodeSize = (opCodeConfig >>> 8) & 0x1F;
            int allocationOffset = opCodeConfig >>> 13;
            if (opCode == 0x00 || opCodeSize == 0) {
                break;
            }
            int nextPos = pos + opCodeSize * 4;
            if (nextPos > sectionEnd) {
                break;
            }
            handler.handle(opCode, allocationOffset, pos, nextPos);
            pos = nextPos;
        }
    }

    private static void applyOpcode(ByteReader byteReader, int opCode, int allocationOffset,
                                    int pos, int nextPos, ParticleGenState state) {
        switch (opCode) {
            case 0x01 -> readPrimaryParams(byteReader, nextPos, state);
            case 0x02, 0x03 -> readVelocity(byteReader, nextPos, state);
            case 0x09 -> {
                if (DatBinaryUtils.canRead(byteReader, nextPos, 12)) {
                    state.baseRotation = DatBinaryUtils.readVec3f(byteReader);
                }
            }
            case 0x0F -> {
                if (DatBinaryUtils.canRead(byteReader, nextPos, 12)) {
                    state.baseScale = DatBinaryUtils.readVec3f(byteReader);
                }
            }
            case 0x16 -> readColor(byteReader, nextPos, state);
            case 0x1E -> readBlend(byteReader, nextPos, state);
            case 0x2D, 0x60, 0x61, 0x62, 0x63, 0x6C ->
                    ParticleGeneratorLightingOpcodes.readKeyFrameOpcode(byteReader, opCode, allocationOffset, nextPos, state);
            case 0x55 -> ParticleGeneratorLightingOpcodes.readSpecular(byteReader, pos, nextPos, state);
            case 0x58 -> ParticleGeneratorLightingOpcodes.readPointLight(byteReader, nextPos, state);
            default -> { }
        }
    }

    private static void readPrimaryParams(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 32)) {
            return;
        }
        state.billboardFlags = byteReader.next16();
        state.renderStateFlags = byteReader.next16();
        byteReader.next32();
        state.linkedDataId = DatBinaryUtils.readFixedString(byteReader, nextPos, 4);
        byteReader.next32();
        state.basePosition = DatBinaryUtils.readVec3f(byteReader);
        byteReader.next8();
        state.linkedDataType = byteReader.next8();
        state.maxLifeSpan = byteReader.next16();
    }

    private static void readVelocity(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 12)) {
            return;
        }
        float vx = byteReader.nextFloat();
        float vy = byteReader.nextFloat();
        float vz = byteReader.nextFloat();
        if (Math.abs(vx) > 1e-6f || Math.abs(vy) > 1e-6f || Math.abs(vz) > 1e-6f) {
            state.hasInitialVelocity = true;
        }
    }

    private static void readColor(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 4)) {
            return;
        }
        state.hasColor = true;
        state.colorR = byteReader.next8();
        state.colorG = byteReader.next8();
        state.colorB = byteReader.next8();
        state.colorA = byteReader.next8();
    }

    private static void readBlend(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 2)) {
            return;
        }
        int p0 = byteReader.next8();
        int p1 = byteReader.next8();
        state.blendFuncByte = p0;
        if ((p0 & 0x20) != 0) {
            state.alphaOverride = Math.min(0xFF, p1 * 2);
        }
    }
}

package catalyst.dat.parser;

import catalyst.dat.io.ByteReader;

/**
 * Package-private reader for particle generator keyframe, specular, and point-light opcodes.
 */
final class ParticleGeneratorLightingOpcodes {

    private ParticleGeneratorLightingOpcodes() {
    }

    static void readKeyFrameOpcode(ByteReader byteReader, int opCode, int allocationOffset,
                                   int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 8)) {
            return;
        }
        byteReader.next32();
        String kfId = DatBinaryUtils.readFixedString(byteReader, nextPos, 4);
        if (kfId.isEmpty()) {
            return;
        }
        state.keyFrameByAlloc.put(allocationOffset, kfId);
        if (opCode == 0x2D && state.lifeAlphaKeyFrameId.isEmpty()) {
            state.lifeAlphaKeyFrameId = kfId;
        } else if (opCode == 0x60 && state.todRKeyFrameId.isEmpty()) {
            state.todRKeyFrameId = kfId;
        } else if (opCode == 0x61 && state.todGKeyFrameId.isEmpty()) {
            state.todGKeyFrameId = kfId;
        } else if (opCode == 0x62 && state.todBKeyFrameId.isEmpty()) {
            state.todBKeyFrameId = kfId;
        } else if (opCode == 0x63 && state.todAKeyFrameId.isEmpty()) {
            state.todAKeyFrameId = kfId;
        } else if (opCode == 0x6C && state.todPointLightThetaKeyFrameId.isEmpty()) {
            state.todPointLightThetaKeyFrameId = kfId;
        }
    }

    static void readSpecular(ByteReader byteReader, int pos, int nextPos, ParticleGenState state) {
        if (pos + 4 + 32 > nextPos) {
            return;
        }
        byteReader.setPosition(pos + 4 + 28);
        state.hasSpecularParams = true;
        state.specularR = byteReader.next8();
        state.specularG = byteReader.next8();
        state.specularB = byteReader.next8();
        state.specularA = byteReader.next8();
    }

    static void readPointLight(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 16)) {
            return;
        }
        state.hasPointLightParams = true;
        state.pointLightRange = byteReader.nextFloat();
        state.pointLightTheta = byteReader.nextFloat();
        state.pointLightRangeMultiplier = mapPointLightMultiplier(byteReader.nextFloat());
        state.pointLightThetaMultiplier = mapPointLightMultiplier(byteReader.nextFloat());
    }

    private static float mapPointLightMultiplier(float base) {
        if (base >= 0.0f) {
            return (float) Math.pow(2.0, base);
        }
        return base >= -1.0f ? 1.0f + base : 0.0f;
    }
}

package com.ffxi.parser;

import com.ffxi.io.ByteReader;
import com.ffxi.model.ParticleKeyFrameResource;
import com.ffxi.model.Vec3f;
import com.ffxi.model.ZoneEffectGeneratorResource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private parser for particle DAT sections:
 * {@link SectionType#S19_ParticleKeyFrameData} and {@link SectionType#S05_ParticleGenerator}.
 */
final class ParticleSectionParser {

    private ParticleSectionParser() {
    }

    static ParticleKeyFrameResource parseKeyFrame(SectionHeader header, ByteReader byteReader) {
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        byteReader.setPosition(header.getDataStartPosition());
        List<ParticleKeyFrameResource.Entry> entries = new ArrayList<>();
        while (DatBinaryUtils.canRead(byteReader, sectionEnd, 8) && entries.size() < 4096) {
            float time = byteReader.nextFloat();
            float value = byteReader.nextFloat();
            entries.add(new ParticleKeyFrameResource.Entry(time, value));
            if (time == 1.0f) {
                break;
            }
        }
        return new ParticleKeyFrameResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                entries
        );
    }

    static ZoneEffectGeneratorResource parseGenerator(SectionHeader header, ByteReader byteReader) {
        int sectionStart = header.getSectionStartPosition();
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        DatBinaryUtils.requireCanReadAt(sectionStart, sectionEnd, 0x90,
                "particle generator header", header.getSectionId());

        byteReader.setPosition(header.getDataStartPosition());
        int attachType = byteReader.next16() & 0x0F;

        byteReader.setPosition(sectionStart + 0x79);
        boolean autoRun = (byteReader.next8() & 0x10) != 0;

        byteReader.setPosition(sectionStart + 0x80);
        byteReader.next32(); // section1Offset
        int section2Offset = byteReader.next32();
        int section3Offset = byteReader.next32();

        ParticleGenState state = new ParticleGenState();
        if (section2Offset >= 0x90 && sectionStart + section2Offset < sectionEnd) {
            parseParticleGenSec2(byteReader, sectionStart + section2Offset, sectionEnd, state);
        }
        if (section3Offset >= 0x90 && sectionStart + section3Offset < sectionEnd) {
            parseParticleGenSec3(byteReader, sectionStart + section3Offset, sectionEnd, state);
        }

        return new ZoneEffectGeneratorResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                sectionStart,
                header.getSectionSize(),
                autoRun,
                attachType,
                state.billboardFlags,
                state.renderStateFlags,
                state.linkedDataId,
                state.linkedDataType,
                state.basePosition,
                state.baseRotation,
                state.baseScale,
                state.maxLifeSpan,
                state.hasInitialVelocity,
                state.hasColor,
                state.colorR,
                state.colorG,
                state.colorB,
                state.colorA,
                state.blendFuncByte,
                state.alphaOverride,
                state.hasSpecularParams,
                state.specularR,
                state.specularG,
                state.specularB,
                state.specularA,
                state.lifeAlphaKeyFrameId,
                state.todRKeyFrameId,
                state.todGKeyFrameId,
                state.todBKeyFrameId,
                state.todAKeyFrameId,
                state.hasPointLightParams,
                state.pointLightRange,
                state.pointLightTheta,
                state.pointLightRangeMultiplier,
                state.pointLightThetaMultiplier,
                state.todPointLightThetaKeyFrameId,
                state.uvScrollU,
                state.uvScrollV
        );
    }

    private static float mapPointLightMultiplier(float base) {
        if (base >= 0.0f) {
            return (float) Math.pow(2.0, base);
        }
        if (base >= -1.0f) {
            return 1.0f + base;
        }
        return 0.0f;
    }

    private static void parseParticleGenSec2(ByteReader byteReader, int startPos, int sectionEnd, ParticleGenState state) {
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
            applyParticleGenSec2Opcode(byteReader, opCode, allocationOffset, pos, nextPos, state);
            pos = nextPos;
        }
    }

    private static void applyParticleGenSec2Opcode(ByteReader byteReader, int opCode, int allocationOffset,
            int pos, int nextPos, ParticleGenState state) {
        switch (opCode) {
            case 0x01 -> readParticleGenPrimaryParams(byteReader, nextPos, state);
            case 0x02, 0x03 -> readParticleGenVelocity(byteReader, nextPos, state);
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
            case 0x16 -> readParticleGenColor(byteReader, nextPos, state);
            case 0x1E -> readParticleGenBlend(byteReader, nextPos, state);
            case 0x2D, 0x60, 0x61, 0x62, 0x63, 0x6C ->
                    readParticleGenKeyFrameOpcode(byteReader, opCode, allocationOffset, nextPos, state);
            case 0x55 -> readParticleGenSpecular(byteReader, pos, nextPos, state);
            case 0x58 -> readParticleGenPointLight(byteReader, nextPos, state);
            default -> { }
        }
    }

    private static void readParticleGenPrimaryParams(ByteReader byteReader, int nextPos, ParticleGenState state) {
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

    private static void readParticleGenVelocity(ByteReader byteReader, int nextPos, ParticleGenState state) {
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

    private static void readParticleGenColor(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 4)) {
            return;
        }
        state.hasColor = true;
        state.colorR = byteReader.next8();
        state.colorG = byteReader.next8();
        state.colorB = byteReader.next8();
        state.colorA = byteReader.next8();
    }

    private static void readParticleGenBlend(ByteReader byteReader, int nextPos, ParticleGenState state) {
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

    private static void readParticleGenKeyFrameOpcode(ByteReader byteReader, int opCode, int allocationOffset,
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
        if (opCode == 0x2D && state.lifeAlphaKeyFrameId.isEmpty()) state.lifeAlphaKeyFrameId = kfId;
        else if (opCode == 0x60 && state.todRKeyFrameId.isEmpty()) state.todRKeyFrameId = kfId;
        else if (opCode == 0x61 && state.todGKeyFrameId.isEmpty()) state.todGKeyFrameId = kfId;
        else if (opCode == 0x62 && state.todBKeyFrameId.isEmpty()) state.todBKeyFrameId = kfId;
        else if (opCode == 0x63 && state.todAKeyFrameId.isEmpty()) state.todAKeyFrameId = kfId;
        else if (opCode == 0x6C && state.todPointLightThetaKeyFrameId.isEmpty()) state.todPointLightThetaKeyFrameId = kfId;
    }

    private static void readParticleGenSpecular(ByteReader byteReader, int pos, int nextPos, ParticleGenState state) {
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

    private static void readParticleGenPointLight(ByteReader byteReader, int nextPos, ParticleGenState state) {
        if (!DatBinaryUtils.canRead(byteReader, nextPos, 16)) {
            return;
        }
        state.hasPointLightParams = true;
        state.pointLightRange = byteReader.nextFloat();
        state.pointLightTheta = byteReader.nextFloat();
        state.pointLightRangeMultiplier = mapPointLightMultiplier(byteReader.nextFloat());
        state.pointLightThetaMultiplier = mapPointLightMultiplier(byteReader.nextFloat());
    }

    private static void parseParticleGenSec3(ByteReader byteReader, int startPos, int sectionEnd, ParticleGenState state) {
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
            switch (opCode) {
                case 0x1B -> state.lifeAlphaKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.lifeAlphaKeyFrameId);
                case 0x27 -> {
                    if (DatBinaryUtils.canRead(byteReader, nextPos, 4)) state.uvScrollU = byteReader.nextFloat();
                }
                case 0x28 -> {
                    if (DatBinaryUtils.canRead(byteReader, nextPos, 4)) state.uvScrollV = byteReader.nextFloat();
                }
                case 0x3C -> state.todRKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.todRKeyFrameId);
                case 0x3D -> state.todGKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.todGKeyFrameId);
                case 0x3E -> state.todBKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.todBKeyFrameId);
                case 0x3F -> state.todAKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.todAKeyFrameId);
                case 0x49 -> state.todPointLightThetaKeyFrameId = state.keyFrameByAlloc.getOrDefault(allocationOffset, state.todPointLightThetaKeyFrameId);
                default -> { }
            }
            pos = nextPos;
        }
    }

    private static final class ParticleGenState {
        int billboardFlags;
        int renderStateFlags;
        String linkedDataId = "";
        int linkedDataType;
        Vec3f basePosition = new Vec3f(0.0f, 0.0f, 0.0f);
        Vec3f baseRotation = new Vec3f(0.0f, 0.0f, 0.0f);
        Vec3f baseScale = new Vec3f(1.0f, 1.0f, 1.0f);
        int maxLifeSpan;
        boolean hasInitialVelocity;
        boolean hasColor;
        int colorR = 128;
        int colorG = 128;
        int colorB = 128;
        int colorA = 128;
        int blendFuncByte = -1;
        int alphaOverride = -1;
        boolean hasSpecularParams;
        int specularR;
        int specularG;
        int specularB;
        int specularA;
        final Map<Integer, String> keyFrameByAlloc = new HashMap<>();
        String lifeAlphaKeyFrameId = "";
        String todRKeyFrameId = "";
        String todGKeyFrameId = "";
        String todBKeyFrameId = "";
        String todAKeyFrameId = "";
        boolean hasPointLightParams;
        float pointLightRange;
        float pointLightTheta;
        float pointLightRangeMultiplier = 1.0f;
        float pointLightThetaMultiplier = 1.0f;
        String todPointLightThetaKeyFrameId = "";
        float uvScrollU;
        float uvScrollV;
    }
}

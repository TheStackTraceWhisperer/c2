package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.ZoneEffectGeneratorResource;

/**
 * Package-private parser for {@link SectionType#S05_ParticleGenerator} sections.
 */
final class ParticleGeneratorParser {

    private ParticleGeneratorParser() {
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
        byteReader.next32();
        int section2Offset = byteReader.next32();
        int section3Offset = byteReader.next32();

        ParticleGenState state = new ParticleGenState();
        if (section2Offset >= 0x90 && sectionStart + section2Offset < sectionEnd) {
            ParticleGeneratorSec2Parser.parse(byteReader, sectionStart + section2Offset, sectionEnd, state);
        }
        if (section3Offset >= 0x90 && sectionStart + section3Offset < sectionEnd) {
            parseSec3(byteReader, sectionStart + section3Offset, sectionEnd, state);
        }

        return buildResource(header, sectionStart, autoRun, attachType, state);
    }

    private static ZoneEffectGeneratorResource buildResource(SectionHeader header, int sectionStart,
                                                             boolean autoRun, int attachType,
                                                             ParticleGenState state) {
        return new ZoneEffectGeneratorResource(
                header.getSectionId(), DatBinaryUtils.sectionTypeName(header),
                sectionStart, header.getSectionSize(), autoRun, attachType,
                state.billboardFlags, state.renderStateFlags,
                state.linkedDataId, state.linkedDataType,
                state.basePosition, state.baseRotation, state.baseScale,
                state.maxLifeSpan, state.hasInitialVelocity, state.hasColor,
                state.colorR, state.colorG, state.colorB, state.colorA,
                state.blendFuncByte, state.alphaOverride, state.hasSpecularParams,
                state.specularR, state.specularG, state.specularB, state.specularA,
                state.lifeAlphaKeyFrameId, state.todRKeyFrameId, state.todGKeyFrameId,
                state.todBKeyFrameId, state.todAKeyFrameId, state.hasPointLightParams,
                state.pointLightRange, state.pointLightTheta,
                state.pointLightRangeMultiplier, state.pointLightThetaMultiplier,
                state.todPointLightThetaKeyFrameId, state.uvScrollU, state.uvScrollV
        );
    }

    private static void parseSec3(ByteReader byteReader, int startPos, int sectionEnd, ParticleGenState state) {
        ParticleGeneratorSec2Parser.walkOpcodeStream(byteReader, startPos, sectionEnd,
                (opCode, allocationOffset, pos, nextPos) ->
                        applySec3Opcode(byteReader, opCode, allocationOffset, nextPos, state));
    }

    private static void applySec3Opcode(ByteReader byteReader, int opCode, int allocationOffset,
                                        int nextPos, ParticleGenState state) {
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
    }
}

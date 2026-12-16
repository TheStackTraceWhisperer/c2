package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.AnimationKeyFrame;
import catalyst.dat.model.JointAnimation;
import catalyst.dat.model.SkeletonAnimationResource;

import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser for {@link SectionType#S2B_SkeletonAnimation}.
 */
final class SkeletonAnimationSectionParser {

    private SkeletonAnimationSectionParser() {
    }

    static SkeletonAnimationResource parseSkeletonAnimation(SectionHeader header, ByteReader byteReader) {
        int payloadSize = Math.max(0, header.getSectionSize() - 0x10);
        int sectionEnd = DatBinaryUtils.getSectionEnd(header, byteReader);
        int dataStart = header.getDataStartPosition();
        byteReader.setPosition(dataStart);
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 10, "skeleton animation header", header.getSectionId());

        int unknownHeaderValue = byteReader.next16();
        int jointCount = byteReader.next16();
        int frameCount = byteReader.next16();
        float keyFrameDuration = byteReader.nextFloat();
        int keyFrameTableOffset = byteReader.getPosition();
        DatBinaryUtils.requireCountFits(byteReader, sectionEnd, jointCount, 84,
                "skeleton animation joints", header.getSectionId());

        List<JointAnimation> jointAnimations = new ArrayList<>(jointCount);
        for (int i = 0; i < jointCount; i++) {
            JointAnimation jointAnim = readJointAnimation(
                    byteReader, frameCount, keyFrameTableOffset, sectionEnd, header.getSectionId());
            if (jointAnim != null) {
                jointAnimations.add(jointAnim);
            }
        }

        return new SkeletonAnimationResource(
                header.getSectionId(),
                DatBinaryUtils.sectionTypeName(header),
                header.getSectionStartPosition(),
                header.getSectionSize(),
                payloadSize,
                unknownHeaderValue,
                jointCount,
                frameCount,
                keyFrameDuration,
                keyFrameTableOffset,
                jointAnimations
        );
    }

    private static JointAnimation readJointAnimation(
            ByteReader byteReader, int frameCount, int keyFrameTableOffset, int sectionEnd, String sectionId) {
        DatBinaryUtils.requireCanRead(byteReader, sectionEnd, 84, "skeleton animation joint", sectionId);
        int jointIndex = byteReader.next32();
        int[] rotationOffsets = byteReader.next32(4);
        float[] rotationConsts = byteReader.nextFloat(4);
        int[] translationOffsets = byteReader.next32(3);
        float[] translationConsts = byteReader.nextFloat(3);
        int[] scaleOffsets = byteReader.next32(3);
        float[] scaleConsts = byteReader.nextFloat(3);

        if (hasNegativeOffset(rotationOffsets) || hasNegativeOffset(translationOffsets) || hasNegativeOffset(scaleOffsets)) {
            return null;
        }

        float[][] rotationFrames = readAnimationSequences(
                rotationOffsets, rotationConsts, frameCount, byteReader, keyFrameTableOffset, sectionEnd, sectionId, true);
        float[][] translationFrames = readAnimationSequences(
                translationOffsets, translationConsts, frameCount, byteReader, keyFrameTableOffset, sectionEnd, sectionId, false);
        float[][] scaleFrames = readAnimationSequences(
                scaleOffsets, scaleConsts, frameCount, byteReader, keyFrameTableOffset, sectionEnd, sectionId, false);

        List<AnimationKeyFrame> frames = new ArrayList<>(frameCount);
        for (int frame = 0; frame < frameCount; frame++) {
            frames.add(new AnimationKeyFrame(
                    rotationFrames[0][frame], rotationFrames[1][frame], rotationFrames[2][frame], rotationFrames[3][frame],
                    translationFrames[0][frame], translationFrames[1][frame], translationFrames[2][frame],
                    scaleFrames[0][frame], scaleFrames[1][frame], scaleFrames[2][frame]
            ));
        }
        return new JointAnimation(jointIndex, frames);
    }

    private static boolean hasNegativeOffset(int[] offsets) {
        for (int offset : offsets) {
            if (offset < 0) {
                return true;
            }
        }
        return false;
    }

    private static float[][] readAnimationSequences(
            int[] offsets, float[] constValues, int frameCount, ByteReader byteReader,
            int keyFrameDataOffset, int sectionEnd, String sectionId, boolean wrapConstants) {
        float[][] sequences = new float[offsets.length][frameCount];
        for (int i = 0; i < offsets.length; i++) {
            if (offsets[i] == 0) {
                float constantValue = wrapConstants ? constValues[i] % 10_000.0f : constValues[i];
                for (int frame = 0; frame < frameCount; frame++) {
                    sequences[i][frame] = constantValue;
                }
            } else {
                sequences[i] = readAnimationSequence(
                        offsets[i], frameCount, byteReader, keyFrameDataOffset, sectionEnd, sectionId);
            }
        }
        return sequences;
    }

    private static float[] readAnimationSequence(
            int offset, int frameCount, ByteReader byteReader, int keyFrameDataOffset, int sectionEnd, String sectionId) {
        long sequencePositionLong = keyFrameDataOffset + offset * 4L;
        DatBinaryUtils.requireCanReadAt(
                sequencePositionLong, sectionEnd, frameCount * 4L, "skeleton animation keyframe sequence", sectionId);
        int originalPosition = byteReader.getPosition();
        byteReader.setPosition((int) sequencePositionLong);
        float[] frames = byteReader.nextFloat(frameCount);
        byteReader.setPosition(originalPosition);
        return frames;
    }
}

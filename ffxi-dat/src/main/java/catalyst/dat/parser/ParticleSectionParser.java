package catalyst.dat.parser;


import catalyst.dat.io.SectionHeader;
import catalyst.dat.io.SectionType;
import catalyst.dat.io.ByteReader;
import catalyst.dat.model.ParticleKeyFrameResource;
import catalyst.dat.model.ZoneEffectGeneratorResource;
import java.util.ArrayList;
import java.util.List;

/**
 * Package-private parser facade for particle DAT sections:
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
        return ParticleGeneratorParser.parseGenerator(header, byteReader);
    }
}

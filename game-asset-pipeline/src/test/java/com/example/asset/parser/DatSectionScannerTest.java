package com.example.asset.parser;

import com.example.asset.model.DatSectionHeader;
import com.example.asset.model.SectionType;
import com.example.asset.reader.DatByteReader;
import com.ffxi.DatTestBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DatSectionScannerTest {

    @Test
    @DisplayName("Scans synthetic nested S01_DIRECTORY / S20_TEXTURE / S00_END sections and extracts payloads")
    void testScanSyntheticSectionsAndPayloadExtraction() {
        byte[] rootDir = DatTestBuilder.section("ROOT", SectionType.S01_DIRECTORY.code(), new byte[0]);
        byte[] innerTexPayload = new byte[]{0x11, 0x22, 0x33, 0x44};
        byte[] innerTex = DatTestBuilder.section("TEX0", SectionType.S20_TEXTURE.code(), innerTexPayload);
        byte[] subEnd = DatTestBuilder.section("END0", SectionType.S00_END.code(), new byte[0]);
        byte[] subDir = DatTestBuilder.section("SUBD", SectionType.S01_DIRECTORY.code(), new byte[0]);
        byte[] rootEnd = DatTestBuilder.section("END1", SectionType.S00_END.code(), new byte[0]);
        byte[] trailing = DatTestBuilder.section("LATE", SectionType.S20_TEXTURE.code(), new byte[]{0x55});

        byte[] dat = DatTestBuilder.concat(rootDir, subDir, innerTex, subEnd, rootEnd, trailing);
        DatByteReader reader = new DatByteReader(dat);
        List<DatSectionHeader> sections = DatSectionScanner.scanSections(reader);

        // Root dir (depth 0->1), nested dir (depth 1->2), inner tex, subEnd (depth 2->1), rootEnd (depth 1->0) exits before trailing
        assertThat(sections).extracting(DatSectionHeader::sectionId)
                .containsExactly("ROOT", "SUBD", "TEX0", "END0", "END1");

        DatSectionHeader texHeader = sections.get(2);
        assertEquals(SectionType.S20_TEXTURE, texHeader.sectionType());
        DatByteReader extracted = DatSectionScanner.extractPayload(reader, texHeader);
        assertEquals(texHeader.sectionSize() - 16, extracted.remaining());
        assertEquals(0x11, extracted.nextU8());
        assertEquals(0x22, extracted.nextU8());
        assertEquals(0x33, extracted.nextU8());
        assertEquals(0x44, extracted.nextU8());
    }
}

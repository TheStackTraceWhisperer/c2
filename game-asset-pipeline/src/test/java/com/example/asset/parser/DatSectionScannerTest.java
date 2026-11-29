package com.example.asset.parser;

import com.example.asset.config.FfxiPathConfig;
import com.example.asset.model.DatSectionHeader;
import com.example.asset.model.SectionType;
import com.example.asset.reader.DatByteReader;
import com.ffxi.DatTestBuilder;
import com.ffxi.crypto.KeyTables;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FileUtil;
import com.ffxi.model.DatResourceGraph;
import com.ffxi.model.DirectoryResource;
import com.ffxi.model.ResourceNode;
import com.ffxi.model.ZoneMeshResource;
import com.ffxi.parser.DatParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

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

//     @Test
//     @DisplayName("Stops scanning gracefully on zero/invalid section size and handles system 0.DAT (when present)")
//     void testStopsOnZeroSectionSizeAndOptionalSystemDat() throws Exception {
//         byte[] invalidHeader = new byte[32]; // size word = 0 -> stop safely on first header
//         assertThat(DatSectionScanner.scanSections(new DatByteReader(invalidHeader)))
//                 .singleElement()
//                 .satisfies(h -> assertEquals(0, h.sectionSize()));
//
//         Optional<Path> sysDat = FfxiPathConfig.resolveRomFile("ROM/0/0.DAT");
//         if (sysDat.isPresent()) {
//             DatByteReader sysReader = new DatByteReader(Files.readAllBytes(sysDat.get()));
//             List<DatSectionHeader> sysSections = DatSectionScanner.scanSections(sysReader);
//             assertFalse(sysSections.isEmpty());
//             assertEquals(SectionType.S01_DIRECTORY, sysSections.get(0).sectionType());
//             assertTrue(sysSections.stream().allMatch(s -> s.sectionSize() > 0 && s.dataStartPosition() <= s.sectionEndPosition()));
//         }
//     }
//
//     @Test
//     @DisplayName("Scans and parses South San d'Oria (ROM/1/31.DAT) through DatSectionScanner and DatParser (retail DATs required)")
//     void testScanSouthSanDoriaSections() throws Exception {
//         Optional<Path> dat = FfxiPathConfig.resolveRomFile("ROM/1/31.DAT");
//         assumeTrue(dat.isPresent(), "Retail FFXI ROM/1/31.DAT not found under " + FfxiPathConfig.resolveFfxiInstallDirectory());
//         var dllFile = FileUtil.resolveCaseInsensitive(FfxiPathConfig.resolveFfxiInstallDirectory().toFile(), "FFXiMain.dll");
//         assumeTrue(dllFile != null && dllFile.exists(), "FFXiMain.dll required to decrypt zone DAT sections");
//         KeyTables.loadFromDll(new ByteReader(Files.readAllBytes(dllFile.toPath()), dllFile.getName()));
//
//         byte[] bytes = Files.readAllBytes(dat.get());
//         DatByteReader reader = new DatByteReader(bytes);
//         List<DatSectionHeader> sections = DatSectionScanner.scanSections(reader);
//
//         assertNotNull(sections);
//         assertFalse(sections.isEmpty());
//         assertThat(sections).anyMatch(s -> s.sectionType() == SectionType.S20_TEXTURE);
//         assertThat(sections).anyMatch(s -> s.sectionType() == SectionType.S2E_ZONE_MESH);
//
//         DatResourceGraph graph = DatParser.parseResourceGraph(new ByteReader(bytes, "31.DAT"));
//         List<ZoneMeshResource> zoneMeshes = collectZoneMeshes(graph.rootDirectory());
//         assertThat(zoneMeshes).isNotEmpty();
//         assertThat(zoneMeshes).anySatisfy(zm -> {
//             assertThat(zm.meshName()).isNotBlank();
//             assertThat(zm.meshChunks()).isNotEmpty();
//         });
//     }

    private static List<ZoneMeshResource> collectZoneMeshes(DirectoryResource dir) {
        List<ZoneMeshResource> out = new java.util.ArrayList<>();
        for (ResourceNode child : dir.children()) {
            if (child instanceof ZoneMeshResource zm) {
                out.add(zm);
            } else if (child instanceof DirectoryResource sub) {
                out.addAll(collectZoneMeshes(sub));
            }
        }
        return out;
    }
}

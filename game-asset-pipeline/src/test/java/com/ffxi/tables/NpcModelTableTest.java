package com.ffxi.tables;

import com.example.asset.parser.ZoneDefParser;
import com.example.asset.reader.DatByteReader;
import com.ffxi.io.ByteReader;
import com.ffxi.parser.DatParser;
import com.ffxi.parser.InitSchedulerParser;
import com.ffxi.parser.InitSchedulerParser.InitSchedulerResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NpcModelTableTest {

    @Test
    void npcModelTableCoversAllFourRangesAndNegative() {
        assertThat(NpcModelTable.getNpcModelFileIndex(-1)).isEqualTo(-1);
        assertThat(NpcModelTable.getNpcModelFileIndex(-100)).isEqualTo(-1);

        // Range 1: 0..1499 -> 1300 + m
        assertThat(NpcModelTable.getNpcModelFileIndex(0)).isEqualTo(1300);
        assertThat(NpcModelTable.getNpcModelFileIndex(64)).isEqualTo(1364);
        assertThat(NpcModelTable.getNpcModelFileIndex(78)).isEqualTo(1378);
        assertThat(NpcModelTable.getNpcModelFileIndex(138)).isEqualTo(1438);
        assertThat(NpcModelTable.getNpcModelFileIndex(142)).isEqualTo(1442);
        assertThat(NpcModelTable.getNpcModelFileIndex(268)).isEqualTo(1568);
        assertThat(NpcModelTable.getNpcModelFileIndex(1499)).isEqualTo(2799);

        // Range 2: 1500..2999 -> 51795 + (m - 1500)
        assertThat(NpcModelTable.getNpcModelFileIndex(1500)).isEqualTo(51795);
        assertThat(NpcModelTable.getNpcModelFileIndex(1977)).isEqualTo(52272);
        assertThat(NpcModelTable.getNpcModelFileIndex(2920)).isEqualTo(53215);
        assertThat(NpcModelTable.getNpcModelFileIndex(2999)).isEqualTo(53294);

        // Range 3: 3000..3499 -> 96907 + m
        assertThat(NpcModelTable.getNpcModelFileIndex(3000)).isEqualTo(99907);
        assertThat(NpcModelTable.getNpcModelFileIndex(3499)).isEqualTo(100406);

        // Range 4: >= 3500 -> 98239 + m
        assertThat(NpcModelTable.getNpcModelFileIndex(3500)).isEqualTo(101739);
        assertThat(NpcModelTable.getNpcModelFileIndex(4000)).isEqualTo(102239);

        assertThat(NpcModelTable.getNpcModelPath(64, null)).isNull();
    }

    @Test
    void parsersHandleNullEmptyAndTinyInputsWithoutThrowing() {
        assertThat(InitSchedulerParser.parse(null)).isEqualTo(InitSchedulerResult.EMPTY);
        assertThat(InitSchedulerParser.parse(new byte[0])).isEqualTo(InitSchedulerResult.EMPTY);
        assertThat(InitSchedulerParser.parse(new byte[8])).isEqualTo(InitSchedulerResult.EMPTY);

        assertThat(ZoneDefParser.parseFromDat(new DatByteReader(new byte[0]))).isEmpty();
        assertThat(ZoneDefParser.parseFromDat(new DatByteReader(new byte[64]))).isEmpty();

        assertThat(DatParser.parseSections(null)).isEmpty();
        assertThat(DatParser.parseResourceGraph(null).rootDirectory().children()).isEmpty();
        assertThat(DatParser.parseSections(new ByteReader(new byte[5], "tiny"))).isEmpty();
        assertThat(DatParser.parseResourceGraph(new ByteReader(new byte[5], "tiny")).rootDirectory().children()).isEmpty();
    }
}

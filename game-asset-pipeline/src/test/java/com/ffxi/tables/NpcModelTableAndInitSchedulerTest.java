package com.ffxi.tables;

import static org.assertj.core.api.Assertions.assertThat;

import static com.ffxi.DatTestBuilder.*;
import com.ffxi.io.ByteReader;
import com.ffxi.io.FileTableManager;
import com.ffxi.parser.InitSchedulerParser;
import com.ffxi.parser.InitSchedulerParser.InitSchedulerResult;
import com.ffxi.parser.InitSchedulerParser.MotionOp;
import com.ffxi.parser.InitSchedulerParser.ScriptedLook;
import com.ffxi.parser.SectionType;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class NpcModelTableAndInitSchedulerTest {

    // -------------------------------------------------------------------------
    // Pure unit tests: NpcModelTable
    // -------------------------------------------------------------------------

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

    // -------------------------------------------------------------------------
    // Pure unit tests: RaceGenderConfig
    // -------------------------------------------------------------------------


    // -------------------------------------------------------------------------
    // Pure unit tests: EquipmentModelTable holes and NPC/Chocobo slot rules
    // -------------------------------------------------------------------------

    @Test
    void equipmentModelTableHandlesHolesAndNpcSlotRules() {
        byte[] raw = new byte[EquipmentModelTable.TABLE_SIZE_BYTES];
        ByteReader writer = new ByteReader(raw);

        // HumeM (equipmentTableIndex = 1), Main slot (index = 6):
        // entry 0: offset=1000, count=10  -> modelId 0..9  => 1000..1009
        // entry 1: offset=0,    count=0   -> empty entry (skipped, does not advance count)
        // entry 2: offset=0,    count=5   -> HOLE for modelId 10..14 => -1 (MUST advance count!)
        // entry 3: offset=2000, count=4   -> modelId 15..18 => 2000..2003
        writeEquipEntry(writer, RaceGenderConfig.HumeM, ItemModelSlot.Main, 0, 1000, 10);
        writeEquipEntry(writer, RaceGenderConfig.HumeM, ItemModelSlot.Main, 1, 0, 0);
        writeEquipEntry(writer, RaceGenderConfig.HumeM, ItemModelSlot.Main, 2, 0, 5);
        writeEquipEntry(writer, RaceGenderConfig.HumeM, ItemModelSlot.Main, 3, 2000, 4);

        // HumeChildM (NPC race): populate Face, Body, Main, Sub, Range to verify Main/Sub/Range are blocked
        writeEquipEntry(writer, RaceGenderConfig.HumeChildM, ItemModelSlot.Face, 0, 3000, 64);
        writeEquipEntry(writer, RaceGenderConfig.HumeChildM, ItemModelSlot.Body, 0, 3100, 64);
        writeEquipEntry(writer, RaceGenderConfig.HumeChildM, ItemModelSlot.Main, 0, 3200, 16);
        writeEquipEntry(writer, RaceGenderConfig.HumeChildM, ItemModelSlot.Sub, 0, 3300, 16);
        writeEquipEntry(writer, RaceGenderConfig.HumeChildM, ItemModelSlot.Range, 0, 3400, 16);

        // Chocobo (NPC + chocobo): populate Face, Body, Main to verify Face & Main are blocked
        writeEquipEntry(writer, RaceGenderConfig.Chocobo, ItemModelSlot.Face, 0, 4000, 8);
        writeEquipEntry(writer, RaceGenderConfig.Chocobo, ItemModelSlot.Body, 0, 4100, 8);
        writeEquipEntry(writer, RaceGenderConfig.Chocobo, ItemModelSlot.Main, 0, 4200, 8);

        EquipmentModelTable table = EquipmentModelTable.parseTable(new ByteReader(raw));

        // Hole-safe assertions
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 0)).isEqualTo(1000);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 9)).isEqualTo(1009);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 10)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 14)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 15)).isEqualTo(2000);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 18)).isEqualTo(2003);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, 19)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, ItemModelSlot.Main, -1)).isEqualTo(-1);
        assertThat(table.getEntryCount(RaceGenderConfig.HumeM, ItemModelSlot.Main)).isEqualTo(19);

        // NPC child slot rules
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Face, 20)).isEqualTo(3020);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Body, 20)).isEqualTo(3120);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Main, 0)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Sub, 0)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeChildM, ItemModelSlot.Range, 0)).isEqualTo(-1);
        assertThat(table.getEntryCount(RaceGenderConfig.HumeChildM, ItemModelSlot.Main)).isEqualTo(0);

        // Chocobo slot rules
        assertThat(table.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Face, 0)).isEqualTo(-1);
        assertThat(table.getEntryCount(RaceGenderConfig.Chocobo, ItemModelSlot.Face)).isEqualTo(0);
        assertThat(table.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Body, 3)).isEqualTo(4103);
        assertThat(table.getFileTableIndex(RaceGenderConfig.Chocobo, ItemModelSlot.Main, 0)).isEqualTo(-1);

        // Null guards
        assertThat(table.getFileTableIndex(null, ItemModelSlot.Body, 0)).isEqualTo(-1);
        assertThat(table.getFileTableIndex(RaceGenderConfig.HumeM, null, 0)).isEqualTo(-1);
        assertThat(table.getItemModelPath(RaceGenderConfig.HumeM, ItemModelSlot.Main, 0, null)).isNull();
    }

    @Test
    void characterIdToResourceIdReturnsNullUpperBodyAnimForNonPlayableRaces() {
        FileTableManager ftm = new FileTableManager();
        ByteReader dummyDll = new ByteReader(new byte[64]);
        assertThat(CharacterIdToResourceId.getUpperBodyAnimationPath(RaceGenderConfig.HumeChildM, dummyDll, ftm))
                .isNull();
        assertThat(CharacterIdToResourceId.getUpperBodyAnimationPath(RaceGenderConfig.Chocobo, dummyDll, ftm))
                .isNull();
    }

    // -------------------------------------------------------------------------
    // Pure unit tests: Synthetic InitSchedulerParser
    // -------------------------------------------------------------------------

    @Test
    void initSchedulerParsesBaseModelIdLookMotionOpsAndRecursiveWeaponHides() {
        // Chunk "init" sets:
        //   0x98 baseModelId = 1976
        //   0x8d..0x95 look: race=3, face=8, head=28, body=28, hands=28, legs=28, feet=28, main=5, sub=2
        //   0x8c motionOp = 1, 0x79 motionOp = 2, 0xa4 motionOp = 3, 0xa5 motionOp = 4
        //   0x3b calls "wof\0" (trailing NUL!) -> sets 0x75 wep4=1, calls "sub " (trailing space!)
        //   "sub " sets 0xa3 wep1=1 and 0x75 wep3=1 then 0x75 wep3=0 (re-shown)
        byte[] initRecords = concat(
                op12(0x98, 1976),
                op12(0x8d, 3),
                op12(0x8e, 8),
                op12(0x8f, 28),
                op12(0x90, 28),
                op12(0x91, 28),
                op12(0x92, 28),
                op12(0x93, 28),
                op12(0x94, 5),
                op12(0x95, 2),
                op12(0x8c, 1),
                op12(0x79, 2),
                op12(0xa4, 3),
                op12(0xa5, 4),
                opCall3b("wof\0"),
                new byte[]{0, 0, 0, 0}
        );

        byte[] wofRecords = concat(
                opWeaponHide(0x75, 1, (short) 4),
                opCall3b("sub "),
                new byte[]{0, 0, 0, 0}
        );

        byte[] subRecords = concat(
                opWeaponHide(0xa3, 1, (short) 1),
                opWeaponHide(0x75, 1, (short) 3),
                opWeaponHide(0x75, 0, (short) 3),
                new byte[]{0, 0, 0, 0}
        );

        byte[] dat = concat(
                section("init", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(initRecords)),
                section("wof\0", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(wofRecords)),
                section("sub ", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(subRecords)),
                section("end\0", SectionType.S00_End.getCode(), new byte[0])
        );

        InitSchedulerResult result = InitSchedulerParser.parse(dat);
        assertThat(result.baseModelId()).isEqualTo(Optional.of(1976));
        assertThat(result.scriptedLook()).isEqualTo(Optional.of(
                new ScriptedLook(3, 8, 28, 28, 28, 28, 28, 5, 2)));
        assertThat(result.motionOps()).containsExactly(
                new MotionOp(0x8c, 1),
                new MotionOp(0x79, 2),
                new MotionOp(0xa4, 3),
                new MotionOp(0xa5, 4)
        );
        assertThat(result.hiddenWeaponMask()).isEqualTo((1 << 1) | (1 << 4));
        assertThat(result.isWeaponHidden(1)).isTrue();
        assertThat(result.isWeaponHidden(4)).isTrue();
        assertThat(result.isWeaponHidden(3)).isFalse();
        assertThat(result.isWeaponHidden(2)).isFalse();
        assertThat(result.isWeaponHidden(-1)).isFalse();
    }

    @Test
    void initSchedulerStopsRecursionAtMaxDepthFour() {
        // Depth 0: init -> c1 (depth 1) -> c2 (depth 2) -> c3 (depth 3) -> c4 (depth 4, runs 0x75 wep5=1, does NOT recurse to c5)
        byte[] dat = concat(
                section("init", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(opCall3b("c1  "), new byte[4]))),
                section("c1\0\0", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(opCall3b("c2\0\0"), new byte[4]))),
                section("c2  ", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(opCall3b("c3  "), new byte[4]))),
                section("c3  ", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(opCall3b("c4  "), new byte[4]))),
                section("c4  ", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(
                        opWeaponHide(0x75, 1, (short) 5),
                        opCall3b("c5  "),
                        new byte[4]))),
                section("c5  ", SectionType.S07_EffectRoutine.getCode(), schedulerPayload(concat(
                        opWeaponHide(0x75, 1, (short) 6),
                        new byte[4])))
        );

        InitSchedulerResult result = InitSchedulerParser.parse(dat);
        assertThat(result.isWeaponHidden(5)).isTrue();
        assertThat(result.isWeaponHidden(6)).isFalse();
        assertThat(result.hiddenWeaponMask()).isEqualTo(1 << 5);
    }

    @Test
    void initSchedulerEmptyAndNullReturnEmpty() {
        assertThat(InitSchedulerParser.parse(null)).isEqualTo(InitSchedulerResult.EMPTY);
        assertThat(InitSchedulerParser.parse(new byte[0])).isEqualTo(InitSchedulerResult.EMPTY);
        assertThat(InitSchedulerParser.parse(new byte[8])).isEqualTo(InitSchedulerResult.EMPTY);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static void writeEquipEntry(
            ByteReader writer,
            RaceGenderConfig race,
            ItemModelSlot slot,
            int entryIdx,
            int tableOffset,
            int entryCount
    ) {
        int pos = EquipmentModelTable.RACE_TABLE_SIZE_BYTES * (race.equipmentTableIndex - 1)
                + EquipmentModelTable.SLOT_TABLE_STRIDE_BYTES * slot.index
                + EquipmentModelTable.ENTRY_SIZE_BYTES * entryIdx;
        writer.setPosition(pos);
        writer.write32(tableOffset);
        writer.write32(entryCount);
    }

    private static byte[] schedulerPayload(byte[] records) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // 16 bytes header + 4 bytes offset to record stream (= 20)
        for (int i = 0; i < 16; i++) {
            o.write(0);
        }
        le32(o, 20);
        o.writeBytes(records);
        return o.toByteArray();
    }

    private static byte[] op12(int op, int value) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(12);
        o.write(op & 0xFF);
        o.write(3); // 3 * 4 = 12 bytes
        le16(o, 0);
        le32(o, 0);
        le32(o, value);
        return o.toByteArray();
    }

    private static byte[] opCall3b(String callee4) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(12);
        o.write(0x3b);
        o.write(3); // 12 bytes
        le16(o, 0);
        le32(o, 0);
        fixedAscii(o, callee4, 4);
        return o.toByteArray();
    }

    private static byte[] opWeaponHide(int op, int hideFlag, short wepIndex) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(16);
        o.write(op & 0xFF);
        o.write(4); // 4 * 4 = 16 bytes (>= 14)
        le16(o, 0);
        le32(o, 0);
        le32(o, hideFlag);
        le16(o, wepIndex & 0xFFFF);
        le16(o, 0);
        return o.toByteArray();
    }
}

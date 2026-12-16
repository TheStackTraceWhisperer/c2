package catalyst.dat.model;

import catalyst.dat.parser.ZoneInteractionParser;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RawZoneRecordsTest {

    @Test
    void rawCollisionAndInteractionRecordsPreserveImmutableData() {
        float[] mat16 = new float[16];
        mat16[0] = 1.0f;
        RawCollisionTransform xf = new RawCollisionTransform(
                16, mat16, mat16, 2, 0x7, 9, 0x01020304, null, Float.NaN, Float.NaN);
        assertThat(xf.environmentId()).isEmpty();
        assertThat(xf.yMin()).isEqualTo(Float.NEGATIVE_INFINITY);
        assertThat(xf.yMax()).isEqualTo(Float.POSITIVE_INFINITY);
        assertThat(xf.toWorldSpace16()[0]).isEqualTo(1.0f);
        mat16[0] = 99.0f;
        assertThat(xf.toWorldSpace16()[0]).isEqualTo(1.0f);

        RawCollisionTriangle tri = new RawCollisionTriangle(
                0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f, 0x1000, 3);
        RawCollisionMesh mesh = new RawCollisionMesh(32, List.of(tri));
        RawCollisionObject obj = new RawCollisionObject(48, mesh, xf);
        RawCollisionObjectGroup group = new RawCollisionObjectGroup(64, List.of(obj));
        ZoneCollisionData gridData = new ZoneCollisionData(
                1, 1, 16, 16, 1, 1, new RawCollisionObjectGroup[][]{{group}});
        assertThat(gridData.grid()[0][0].collisionObjects()).containsExactly(obj);

        RawZoneInteraction rid = new RawZoneInteraction(
                1f, 2f, 3f, 0f, 0f, 0f, 4f, 5f, 6f, "z001", "z002", 7, 1, 0, (short) 0, (short) 0);
        assertThat(rid.sourceId()).isEqualTo("z001");
        assertThat(rid.param()).isEqualTo(7);

        assertThatThrownBy(() -> new RawCollisionTransform(0, new float[4], mat16, 0, 0, null, 0, "", 0f, 0f))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void zoneInteractionParserParsesSyntheticRidSectionIntoRawRecords() {
        byte[] dat = new byte[144];
        ByteBuffer buf = ByteBuffer.wrap(dat).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("rid ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(0x36 | (8 << 7));
        buf.position(16);
        buf.put("RID ".getBytes(StandardCharsets.US_ASCII));
        buf.position(32);
        buf.putInt(20);
        buf.putInt(1);
        buf.position(52);
        buf.putFloat(10f).putFloat(-2f).putFloat(20f);
        buf.putFloat(0f).putFloat(0.5f).putFloat(0f);
        buf.putFloat(4f).putFloat(6f).putFloat(8f);
        buf.put("z6e4".getBytes(StandardCharsets.US_ASCII));
        buf.put("z6f1".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(231);
        buf.putInt((7 << 16) | 0x10);
        buf.putShort((short) 0).putShort((short) -512);
        buf.position(128);
        buf.put("end ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(1 << 7);

        List<RawZoneInteraction> parsed = ZoneInteractionParser.parseInteractions(dat);
        assertThat(parsed).hasSize(1);
        RawZoneInteraction item = parsed.get(0);
        assertThat(item.sourceId()).isEqualTo("z6e4");
        assertThat(item.destId()).isEqualTo("z6f1");
        assertThat(item.posX()).isEqualTo(10f);
        assertThat(item.floor1()).isEqualTo((short) -512);
    }
}

package catalyst.dat.io;

import org.joml.Vector3f;

public class ByteReader {
    private final byte[] bytes;
    private int position;
    private final String resourceName;

    public ByteReader(byte[] bytes, String resourceName) {
        this.bytes = bytes != null ? bytes : new byte[0];
        this.position = 0;
        this.resourceName = resourceName != null ? resourceName : "";
    }

    public ByteReader(byte[] bytes) {
        this(bytes, "");
    }

    public byte[] getBytes() {
        return bytes;
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    public String getResourceName() {
        return resourceName;
    }

    public boolean hasMore() {
        return position < bytes.length;
    }

    public int remaining() {
        return Math.max(0, bytes.length - position);
    }

    public int next8() {
        if (position >= bytes.length) {
            return 0;
        }
        int b = bytes[position] & 0xFF;
        position++;
        return b;
    }

    public int next16() {
        return next8() | (next8() << 8);
    }

    public int next16Signed() {
        return (short) next16();
    }

    public int next32() {
        return next16() | (next16() << 16);
    }

    public float nextFloat() {
        return Float.intBitsToFloat(next32());
    }

    public float[] nextFloat(int amount) {
        float[] dest = new float[amount];
        for (int i = 0; i < amount; i++) {
            dest[i] = nextFloat();
        }
        return dest;
    }

    public int[] next32(int amount) {
        int[] dest = new int[amount];
        for (int i = 0; i < amount; i++) {
            dest[i] = next32();
        }
        return dest;
    }

    public Vector3f nextVector3f() {
        return new Vector3f(nextFloat(), nextFloat(), nextFloat());
    }

    public String nextString(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) next8());
        }
        return sb.toString();
    }

    public String nextZeroTerminatedString() {
        StringBuilder sb = new StringBuilder();
        while (hasMore()) {
            int code = next8();
            if ((code & 0x80) != 0) {
                code = (code << 8) | next8();
            }
            if (code == 0) {
                break;
            }
            sb.append((char) code);
        }
        return sb.toString();
    }

    public byte[] subBuffer(int offset, int size) {
        if (offset < 0 || offset + size > bytes.length) {
            size = Math.max(0, bytes.length - offset);
        }
        byte[] result = new byte[size];
        System.arraycopy(bytes, offset, result, 0, size);
        return result;
    }

    public void align0x10() {
        int remainder = position % 16;
        if (remainder != 0) {
            position += 16 - remainder;
        }
    }

    @Override
    public String toString() {
        return String.format("[%s] Pos: 0x%X | Size: 0x%X", resourceName, position, bytes.length);
    }
}

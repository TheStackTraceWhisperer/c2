package catalyst.dat.io;

/**
 * In-place decryption mutation and specialized read helpers operating on {@link ByteReader}.
 */
public final class ByteReaderMutator {

    private ByteReaderMutator() {
    }

    public static void xorNext(ByteReader reader, byte mask) {
        byte[] bytes = reader.getBytes();
        int position = reader.getPosition();
        if (position < bytes.length) {
            bytes[position] = (byte) (bytes[position] ^ mask);
            reader.setPosition(position + 1);
        }
    }

    public static void swapNext8(ByteReader reader, int offset, int repetitions) {
        byte[] bytes = reader.getBytes();
        int position = reader.getPosition();
        for (int i = 0; i < repetitions; i++) {
            if (position + offset < bytes.length) {
                byte tmp = bytes[position];
                bytes[position] = bytes[position + offset];
                bytes[position + offset] = tmp;
            }
            position++;
        }
        reader.setPosition(position);
    }

    public static int read16(ByteReader reader, int offset) {
        byte[] bytes = reader.getBytes();
        if (offset < 0 || offset + 1 >= bytes.length) {
            return 0;
        }
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }

    public static int next32BE(ByteReader reader) {
        int b0 = reader.next8();
        int b1 = reader.next8();
        int b2 = reader.next8();
        int b3 = reader.next8();
        return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
    }

    public static long next64BE(ByteReader reader) {
        return (((long) next32BE(reader)) << 32) | (next32BE(reader) & 0xFFFFFFFFL);
    }
}

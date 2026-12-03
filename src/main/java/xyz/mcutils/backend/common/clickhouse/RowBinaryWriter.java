package xyz.mcutils.backend.common.clickhouse;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Builds a ClickHouse RowBinary body by hand. Writing the bytes directly is what lets a caller pick
 * the exact variant of a {@code Variant} column, which client-v2's own writers leave to type
 * inference.
 *
 * <p>The bytes accumulate in one growable little-endian buffer that {@link #writeTo} hands out without
 * a copy, because a relay batch is tens of thousands of rows. Not thread safe.
 */
public final class RowBinaryWriter {
    private static final int INITIAL_CAPACITY = 1 << 16;
    private static final int MAX_VARINT_BYTES = 5;

    private ByteBuffer buffer = ByteBuffer.allocate(INITIAL_CAPACITY).order(ByteOrder.LITTLE_ENDIAN);

    public RowBinaryWriter writeInt8(int value) {
        reserve(Byte.BYTES);
        this.buffer.put((byte) value);
        return this;
    }

    /**
     * Marks the next value of a {@code Nullable} column as absent. Nothing follows it for this column.
     */
    public RowBinaryWriter writeNull() {
        return writeInt8(1);
    }

    /**
     * Marks the next value of a {@code Nullable} column as present; the value itself follows.
     */
    public RowBinaryWriter writeNotNull() {
        return writeInt8(0);
    }

    public RowBinaryWriter writeInt32(int value) {
        reserve(Integer.BYTES);
        this.buffer.putInt(value);
        return this;
    }

    /**
     * Also writes {@code UInt64} and {@code DateTime64}: the bytes of an unsigned column are those
     * of the signed value of the same width.
     */
    public RowBinaryWriter writeInt64(long value) {
        reserve(Long.BYTES);
        this.buffer.putLong(value);
        return this;
    }

    public RowBinaryWriter writeString(String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        reserve(MAX_VARINT_BYTES + encoded.length);
        int length = encoded.length;
        while (length >= 0x80) {
            this.buffer.put((byte) ((length & 0x7F) | 0x80));
            length >>>= 7;
        }
        this.buffer.put((byte) length);
        this.buffer.put(encoded);
        return this;
    }

    public int size() {
        return this.buffer.position();
    }

    public void writeTo(OutputStream output) throws IOException {
        output.write(this.buffer.array(), 0, this.buffer.position());
    }

    private void reserve(int bytes) {
        if (this.buffer.remaining() >= bytes) {
            return;
        }
        int capacity = Math.max(this.buffer.capacity() * 2, this.buffer.position() + bytes);
        ByteBuffer grown = ByteBuffer.wrap(Arrays.copyOf(this.buffer.array(), capacity)).order(ByteOrder.LITTLE_ENDIAN);
        grown.position(this.buffer.position());
        this.buffer = grown;
    }
}

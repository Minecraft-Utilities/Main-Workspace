package xyz.mcutils.backend.common.clickhouse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Builds a ClickHouse RowBinary body by hand. Writing the bytes directly is what lets a caller pick
 * the exact variant of a {@code Variant} column instead of leaving it to ClickHouse's type inference.
 */
public final class RowBinaryWriter {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

    public RowBinaryWriter writeInt8(int value) {
        this.bytes.write(value);
        return this;
    }

    public RowBinaryWriter writeInt32(int value) {
        for (int shift = 0; shift < 32; shift += 8) {
            this.bytes.write(value >>> shift);
        }
        return this;
    }

    /**
     * Also writes {@code UInt64} and {@code DateTime64}: the bytes of an unsigned column are those
     * of the signed value of the same width.
     */
    public RowBinaryWriter writeInt64(long value) {
        for (int shift = 0; shift < 64; shift += 8) {
            this.bytes.write((int) (value >>> shift));
        }
        return this;
    }

    public RowBinaryWriter writeString(String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        int length = encoded.length;
        while (length >= 0x80) {
            this.bytes.write((length & 0x7F) | 0x80);
            length >>>= 7;
        }
        this.bytes.write(length);
        this.bytes.write(encoded, 0, encoded.length);
        return this;
    }

    public InputStream toInputStream() {
        return new ByteArrayInputStream(this.bytes.toByteArray());
    }
}

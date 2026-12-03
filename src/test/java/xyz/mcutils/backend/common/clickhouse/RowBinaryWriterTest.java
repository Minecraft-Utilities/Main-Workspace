package xyz.mcutils.backend.common.clickhouse;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RowBinaryWriterTest {
    @Test
    void numbersAreLittleEndianAndStringsAreLengthPrefixedUtf8() throws Exception {
        RowBinaryWriter writer = new RowBinaryWriter();

        writer.writeInt8(255).writeInt32(0x01020304).writeInt64(-2L).writeString("é");

        ByteBuffer expected = ByteBuffer.allocate(1 + 4 + 8 + 1 + 2).order(ByteOrder.LITTLE_ENDIAN);
        expected.put((byte) 255).putInt(0x01020304).putLong(-2L).put((byte) 2).put("é".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals(expected.array(), bytes(writer));
    }

    @Test
    void nullableValuesAreAMarkerByteThenTheValueWhenPresent() throws Exception {
        RowBinaryWriter writer = new RowBinaryWriter();

        writer.writeNull().writeNotNull().writeInt32(7);

        ByteBuffer expected = ByteBuffer.allocate(1 + 1 + 4).order(ByteOrder.LITTLE_ENDIAN);
        expected.put((byte) 1).put((byte) 0).putInt(7);
        assertArrayEquals(expected.array(), bytes(writer));
    }

    @Test
    void bodiesLargerThanTheInitialBufferKeepEveryByte() throws Exception {
        RowBinaryWriter writer = new RowBinaryWriter();
        int rows = 100_000;

        for (long row = 0; row < rows; row++) {
            writer.writeInt64(row).writeInt64(-row);
        }

        byte[] body = bytes(writer);
        assertEquals(rows * 16, writer.size());
        assertEquals(rows * 16, body.length);
        ByteBuffer read = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        for (long row = 0; row < rows; row++) {
            assertEquals(row, read.getLong());
            assertEquals(-row, read.getLong());
        }
    }

    @Test
    void stringsOfAnyLengthUseAVarintPrefix() throws Exception {
        RowBinaryWriter writer = new RowBinaryWriter();
        String text = "x".repeat(300);

        writer.writeString(text);

        byte[] body = bytes(writer);
        assertEquals(2 + 300, body.length);
        assertEquals((byte) (300 & 0x7F | 0x80), body[0]);
        assertEquals((byte) (300 >> 7), body[1]);
    }

    private static byte[] bytes(RowBinaryWriter writer) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writer.writeTo(output);
        return output.toByteArray();
    }
}

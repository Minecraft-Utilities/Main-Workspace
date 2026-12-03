package xyz.mcutils.backend.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TextureIdsTest {
    @Test
    void roundTripsIdsWithAndWithoutLeadingZeroDigits() {
        for (String textureId : new String[]{
                "ab3e5f0c1d2a49b7c8d9e0f1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c",
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                "8ddf878039b70767c4a5bcf4f0c4f65e67f6274e0ac0bd892f9b1ec09a2253fc",
                "5"}) {
            byte[] bytes = TextureIds.toBytes(textureId);
            assertEquals(32, bytes.length);
            assertEquals(textureId, TextureIds.fromBytes(bytes));
        }
    }

    @Test
    void padsOnTheLeftSoStoredBytesMatchTheSqlDecode() {
        byte[] bytes = TextureIds.toBytes("ff");
        byte[] expected = new byte[32];
        expected[31] = (byte) 0xff;
        assertArrayEquals(expected, bytes);
    }

    @Test
    void keepsNullAndRejectsOversizedIds() {
        assertNull(TextureIds.toBytes(null));
        assertNull(TextureIds.fromBytes(null));
        assertThrows(IllegalArgumentException.class, () -> TextureIds.toBytes("1" + "0".repeat(64)));
    }
}

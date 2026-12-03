package xyz.mcutils.backend.common;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class IPUtilsTest {
    @Test
    void hashingIsDeterministicAndThirtyTwoBytes() {
        byte[] first = IPUtils.hashIp("203.0.113.9", "secret");

        assertEquals(32, first.length);
        assertArrayEquals(first, IPUtils.hashIp("203.0.113.9", "secret"));
    }

    @Test
    void theKeyAndTheAddressBothChangeTheHash() {
        byte[] hash = IPUtils.hashIp("203.0.113.9", "secret");

        assertFalse(java.util.Arrays.equals(hash, IPUtils.hashIp("203.0.113.9", "other")));
        assertFalse(java.util.Arrays.equals(hash, IPUtils.hashIp("203.0.113.10", "secret")));
    }

    @Test
    void theHashIsAnHmacNotASaltedDigest() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");

        assertFalse(java.util.Arrays.equals(
                digest.digest("secret203.0.113.9".getBytes(StandardCharsets.UTF_8)),
                IPUtils.hashIp("203.0.113.9", "secret")));
        assertFalse(java.util.Arrays.equals(
                digest.digest("203.0.113.9".getBytes(StandardCharsets.UTF_8)),
                IPUtils.hashIp("203.0.113.9", "secret")));
    }

    @Test
    void matchesTheRfc4231HmacSha256TestVector() {
        // RFC 4231 test case 2.
        byte[] hash = IPUtils.hashIp("what do ya want for nothing?", "Jefe");

        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", HexFormat.of().formatHex(hash));
    }
}

package xyz.mcutils.backend.common;

import lombok.experimental.UtilityClass;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

@UtilityClass
public class IPUtils {
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    /**
     * Keyed hash of an IP, the raw 32 bytes stored in {@code player_view_ips.ip_hash}. The IPv4 space is small
     * enough to enumerate, so a bare or salt-prefixed digest of a leaked table can be reversed; an HMAC cannot
     * without the key.
     */
    public static byte[] hashIp(String ip, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(ip.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not hash the IP address", exception);
        }
    }
}

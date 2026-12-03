package xyz.mcutils.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Connection settings for the ClickHouse server the event store lives on. The url is the HTTP
 * interface, which is what the client-v2 library speaks.
 *
 * <p>{@code socketTimeoutMs} bounds the request-serving reads. {@code longQueryTimeoutMs} is the explicit
 * network timeout of everything that may legitimately run for a while: migrations, relay inserts and
 * the reconciliation. {@code maxConnections} caps the pool the virtual-threaded request handlers share.
 */
@ConfigurationProperties("mc-utils.clickhouse")
public record ClickHouseProperties(
        String url,
        String database,
        String username,
        String password,
        long connectTimeoutMs,
        long socketTimeoutMs,
        long longQueryTimeoutMs,
        int maxConnections
) {
}

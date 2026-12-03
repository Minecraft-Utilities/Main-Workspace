package xyz.mcutils.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Connection settings for the ClickHouse server the event store lives on. The url is the HTTP
 * interface, which is what the client-v2 library speaks.
 */
@ConfigurationProperties("mc-utils.clickhouse")
public record ClickHouseProperties(
        String url,
        String database,
        String username,
        String password,
        long connectTimeoutMs,
        long socketTimeoutMs
) {
}

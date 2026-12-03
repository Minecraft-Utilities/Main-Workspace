package xyz.mcutils.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Master switch over every cache in the application. While it is off the Spring caches are no-ops, the
 * in-memory caches are sized to hold nothing and the Redis caches neither read nor write, so a latency
 * test or benchmark measures the uncached path.
 *
 * <p>Caches built in code take their size from {@link #limit(long)}, so none of them can forget the switch.
 */
@ConfigurationProperties("mc-utils.cache")
public record CacheProperties(@DefaultValue("true") boolean enabled) {

    /**
     * The size bound a cache should be built with: the requested bound while caching is on, and zero
     * (the cache evicts every entry on insert) while it is off.
     */
    public long limit(long bound) {
        return this.enabled ? bound : 0;
    }
}

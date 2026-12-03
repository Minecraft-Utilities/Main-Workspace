package xyz.mcutils.backend.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableCaching
@EnableConfigurationProperties(CacheProperties.class)
public class CacheConfig {

    @Bean
    public CacheManager cacheManager(CacheProperties cacheProperties) {
        if (!cacheProperties.enabled()) {
            return new NoOpCacheManager();
        }
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
            buildCache("geoLookup", 30, TimeUnit.MINUTES, 10_000),
            buildCache("skinByTextureId", 2, TimeUnit.DAYS, 1_000_000),
            buildCache("capeByTextureId", 12, TimeUnit.HOURS, 5_000),
            buildCache("geyserXuid", 6, TimeUnit.HOURS, 100_000),
            buildCache("geyserGamertag", 6, TimeUnit.HOURS, 100_000),
            buildCache("geyserSkin", 1, TimeUnit.HOURS, 100_000),
            buildCache("mojangStatus", 60, TimeUnit.SECONDS, 1),
            buildCache("mojangStatusHistory", 60, TimeUnit.SECONDS, 100)
        ));
        return manager;
    }

    private CaffeineCache buildCache(String name, long ttl, TimeUnit unit, long maxSize) {
        return new CaffeineCache(name, Caffeine.newBuilder()
                .expireAfterWrite(ttl, unit)
                .maximumSize(maxSize)
                .build());
    }
}

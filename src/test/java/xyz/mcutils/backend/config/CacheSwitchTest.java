package xyz.mcutils.backend.config;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import xyz.mcutils.backend.common.redis.RedisBlobCache;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CacheSwitchTest {

    private static final CacheProperties ON = new CacheProperties(true);
    private static final CacheProperties OFF = new CacheProperties(false);

    @Test
    void springCachesStoreNothingWhileOff() {
        CacheManager manager = new CacheConfig().cacheManager(OFF);

        assertInstanceOf(NoOpCacheManager.class, manager);
        manager.getCache("geoLookup").put("key", "value");
        assertNull(manager.getCache("geoLookup").get("key"));
    }

    @Test
    void springCachesStoreWhileOn() {
        SimpleCacheManager manager = (SimpleCacheManager) new CacheConfig().cacheManager(ON);
        manager.afterPropertiesSet();

        manager.getCache("geoLookup").put("key", "value");
        assertEquals("value", manager.getCache("geoLookup").get("key").get());
    }

    @Test
    void sizeLimitIsZeroWhileOff() {
        assertEquals(0, OFF.limit(1_000));
        assertEquals(1_000, ON.limit(1_000));
    }

    @Test
    void memoryCacheBuiltFromTheLimitHoldsNothingWhileOff() {
        Cache<String, byte[]> off = CacheBuilder.newBuilder()
                .maximumWeight(OFF.limit(1024))
                .weigher((String key, byte[] value) -> value.length)
                .build();
        Cache<String, byte[]> on = CacheBuilder.newBuilder()
                .maximumWeight(ON.limit(1024))
                .weigher((String key, byte[] value) -> value.length)
                .build();

        off.put("key", new byte[8]);
        on.put("key", new byte[8]);

        assertNull(off.getIfPresent("key"));
        assertTrue(on.getIfPresent("key") != null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisCacheNeitherReadsNorWritesWhileOff() {
        RedisTemplate<String, byte[]> template = mock(RedisTemplate.class);

        RedisBlobCache cache = new RedisBlobCache(template, OFF);
        cache.set("key", new byte[] {1}, Duration.ofMinutes(1));

        assertEquals(Optional.empty(), cache.get("key"));
        verifyNoInteractions(template);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisCacheUsesRedisWhileOn() {
        RedisTemplate<String, byte[]> template = mock(RedisTemplate.class);
        ValueOperations<String, byte[]> operations = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(operations);
        when(operations.get("key")).thenReturn(new byte[] {1});

        RedisBlobCache cache = new RedisBlobCache(template, ON);
        cache.set("key", new byte[] {1}, Duration.ofMinutes(1));

        assertTrue(cache.get("key").isPresent());
        verify(operations).set(any(), any(), any(Duration.class));
    }
}

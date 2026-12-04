package xyz.mcutils.backend.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import xyz.mcutils.backend.common.redis.RedisBlobCache;
import xyz.mcutils.backend.common.renderer.impl.server.ServerPreviewRenderer;
import xyz.mcutils.backend.model.domain.dns.DNSRecord;
import xyz.mcutils.backend.model.domain.server.Favicon;
import xyz.mcutils.backend.model.domain.server.MOTD;
import xyz.mcutils.backend.model.domain.server.MinecraftServer;
import xyz.mcutils.backend.model.domain.server.Players;
import xyz.mcutils.backend.model.domain.server.java.JavaMinecraftServer;
import xyz.mcutils.backend.model.domain.server.java.JavaVersion;
import xyz.mcutils.backend.service.ServerService;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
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
    void aCacheWithItsOwnFlagNeedsBothSwitchesOn() {
        assertTrue(ON.allows(true));
        assertFalse(ON.allows(false));
        assertFalse(OFF.allows(true));
        assertFalse(OFF.allows(false));
    }

    @Test
    void faviconCacheHoldsNothingWhileOff() {
        MinecraftServer server = JavaMinecraftServer.builder()
                .hostname("mc.example.net").ip("203.0.113.7").port(25565).records(new DNSRecord[0])
                .motd(new MOTD(new String[]{"a", "b"}, new String[]{"a", "b"}, new String[]{"", ""}, "https://x/preview.png"))
                .players(new Players(1, 2, null))
                .version(new JavaVersion("Paper 1.21.4", 769, "1.21.4", "Paper"))
                .favicon(new Favicon(ServerService.DEFAULT_SERVER_ICON, "https://x/favicon.png"))
                .build();

        BufferedImage firstOff = new ServerPreviewRenderer(OFF).getServerFavicon(server);
        ServerPreviewRenderer on = new ServerPreviewRenderer(ON);
        BufferedImage firstOn = on.getServerFavicon(server);

        ServerPreviewRenderer off = new ServerPreviewRenderer(OFF);
        assertNotSame(off.getServerFavicon(server), off.getServerFavicon(server));
        assertSame(firstOn, on.getServerFavicon(server));
        assertNotNull(firstOff);
    }

    @Test
    void memoryCacheBuiltFromTheLimitHoldsNothingWhileOff() {
        Cache<String, byte[]> off = buildMemoryCache(OFF.limit(1024));
        Cache<String, byte[]> on = buildMemoryCache(ON.limit(1024));

        off.put("key", new byte[8]);
        on.put("key", new byte[8]);

        off.cleanUp();
        assertNull(off.getIfPresent("key"));
        assertTrue(on.getIfPresent("key") != null);
    }

    /**
     * Mirrors how the weight-bounded service caches handle the off state, where Caffeine's zero
     * maximum weight would mean unbounded.
     */
    private static Cache<String, byte[]> buildMemoryCache(long maxWeight) {
        if (maxWeight == 0) {
            return Caffeine.<String, byte[]>newBuilder().maximumSize(0).build();
        }
        return Caffeine.newBuilder()
                .maximumWeight(maxWeight)
                .weigher((String key, byte[] value) -> value.length)
                .build();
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

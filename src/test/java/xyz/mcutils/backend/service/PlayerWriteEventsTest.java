package xyz.mcutils.backend.service;

import xyz.mcutils.backend.repository.redis.RecentNameChangeRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.WebSocketHandler;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.common.Tuple;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.model.token.mojang.CapeTextureToken;
import xyz.mcutils.backend.model.token.mojang.MojangProfileToken;
import xyz.mcutils.backend.model.token.mojang.SkinTextureToken;
import xyz.mcutils.backend.repository.postgres.CosmeticFamily;
import xyz.mcutils.backend.repository.postgres.PlayerCreateRepository;
import xyz.mcutils.backend.repository.postgres.PlayerFirstSeenRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;
import xyz.mcutils.backend.repository.postgres.JpaRepositories;
import xyz.mcutils.backend.repository.postgres.PreviousUsernameCheckRepository;
import xyz.mcutils.backend.repository.postgres.RefreshHotRowRepository;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository;
import xyz.mcutils.backend.websocket.WebSocketManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What the player writers record in the first-seen, name and stats tables, against the real migrated schema. The services run behind
 * real transaction proxies, so the mandatory-transaction rule and the rollbacks are the production ones.
 */
@Testcontainers
class PlayerWriteEventsTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Instant LAST_UPDATED = Instant.parse("2026-01-01T00:00:00Z");

    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static RefreshHotRepository refreshHotRepository;
    private static PlayerFirstSeenRepository playerFirstSeenRepository;
    private static PlayerCreateRepository playerCreateRepository;
    private static long originalSkinId;
    private static long otherSkinId;
    private static long originalCapeId;
    private static long otherCapeId;

    private PlayerRepository playerRepository;
    private SkinService skinService;
    private CapeService capeService;
    private PreviousUsernameCheckRepository previousUsernameCheckRepository;
    private PlayerService playerService;

    @BeforeAll
    static void migrate() throws Exception {
        POSTGRES.start();
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .initSql("SET idle_in_transaction_session_timeout = 0")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .load()
                .migrate();
        jdbc = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        JdbcClient client = JdbcClient.create(dataSource);
        refreshHotRepository = new RefreshHotRepository(client, JpaRepositories.of(dataSource).get(RefreshHotRowRepository.class));
        playerFirstSeenRepository = new PlayerFirstSeenRepository(jdbc);
        playerCreateRepository = transactional(new PlayerCreateRepository(client, refreshHotRepository, playerFirstSeenRepository));

        originalSkinId = insertTexture("skins", "01");
        otherSkinId = insertTexture("skins", "02");
        originalCapeId = insertTexture("capes", "03");
        otherCapeId = insertTexture("capes", "04");

        // The persist path records into these metrics, and name changes are pushed to the name-change socket.
        MetricServiceTestSupport.registerMetrics();
        WebSocketHandlerRegistration registration = mock(WebSocketHandlerRegistration.class);
        when(registration.setAllowedOrigins(any())).thenReturn(registration);
        WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
        when(registry.addHandler(any(WebSocketHandler.class), any(String[].class))).thenReturn(registration);
        new WebSocketManager(JsonMapper.builder().build()).registerWebSocketHandlers(registry);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE players, refresh_hot, player_name_log, skin_equip_log, player_skin_first, player_cape_first, cosmetic_read RESTART IDENTITY CASCADE");
        this.playerRepository = mock(PlayerRepository.class);
        this.skinService = mock(SkinService.class);
        this.capeService = mock(CapeService.class);
        this.previousUsernameCheckRepository = mock(PreviousUsernameCheckRepository.class);
        this.playerService = playerService();
    }

    @Test
    void creatingAPlayerWithACapeRecordsSkinCapeAndFirstName() {
        PlayerRow player = newPlayer("Steve", originalSkinId, originalCapeId);

        assertEquals(1, playerCreateRepository.insertAll(List.of(player), NOW));

        long pid = pidOf(player);
        assertEquals(List.of(new NameEntry(pid, "Steve")), nameLog());
        assertEquals(List.of(new OwnedEntry(pid, originalSkinId)), skinEquips());
        assertEquals(List.of(new OwnedEntry(pid, originalCapeId)), capeFirsts());
        assertEquals(1, currentOwners(CosmeticFamily.CAPE, originalCapeId));
    }

    @Test
    void creatingAPlayerWithoutACapeRecordsNoCape() {
        PlayerRow player = newPlayer("Alex", originalSkinId, null);

        playerCreateRepository.insertAll(List.of(player), NOW);

        long pid = pidOf(player);
        assertEquals(List.of(new NameEntry(pid, "Alex")), nameLog());
        assertEquals(List.of(new OwnedEntry(pid, originalSkinId)), skinEquips());
        assertTrue(capeFirsts().isEmpty());
    }

    @Test
    void creatingAnExistingPlayerAgainRecordsNothing() {
        PlayerRow player = newPlayer("Steve", originalSkinId, originalCapeId);
        playerCreateRepository.insertAll(List.of(player), NOW);
        clearChangeLogs();

        assertEquals(0, playerCreateRepository.insertAll(List.of(player), NOW));

        assertTrue(nameLog().isEmpty());
        assertTrue(skinEquips().isEmpty());
    }

    @Test
    void concurrentCreatesOfOneUuidGiveOnePlayerAndOneFirstSeenSet() throws Exception {
        UUID uuid = UUID.randomUUID();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger insertedTotal = new AtomicInteger();
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                PlayerRow player = new PlayerRow(uuid, "Racer", false, skin(originalSkinId, "skin"), cape(originalCapeId, "cape"), NOW);
                futures.add(executor.submit(() -> {
                    start.await();
                    insertedTotal.addAndGet(playerCreateRepository.insertAll(List.of(player), NOW));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        }

        assertEquals(1, insertedTotal.get());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM players WHERE uuid = ?", Integer.class, uuid));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM refresh_hot", Integer.class));
        assertEquals(1, nameLog().size());
        assertEquals(1, skinEquips().size());
        assertEquals(1, capeFirsts().size());
    }

    @Test
    void aRefreshThatChangesSkinCapeAndNameRecordsEachChange() {
        PlayerRow player = existingPlayer("OldName", originalSkinId, originalCapeId);
        stubTextures(otherSkinId, otherCapeId);

        assertTrue(refresh(player, "NewName", "other-skin", "other-cape"));

        long pid = player.getPid();
        assertEquals(List.of(new NameEntry(pid, "NewName")), nameLog());
        assertEquals(List.of(new OwnedEntry(pid, otherSkinId)), skinEquips());
        assertEquals(List.of(new OwnedEntry(pid, otherCapeId)), capeFirsts());
        assertEquals(0, currentOwners(CosmeticFamily.SKIN, originalSkinId));
        assertEquals(0, currentOwners(CosmeticFamily.CAPE, originalCapeId));
    }

    @Test
    void removingTheCapeLowersItsOwnerCountWithoutRecordingAFirstSeen() {
        PlayerRow player = existingPlayer("Steve", originalSkinId, originalCapeId);

        assertTrue(refresh(player, "Steve", "skin", null));

        assertEquals(0, currentOwners(CosmeticFamily.CAPE, originalCapeId));
        assertTrue(capeFirsts().isEmpty());
    }

    @Test
    void gainingACapeRecordsTheCapeAsFirstSeen() {
        PlayerRow player = existingPlayer("Steve", originalSkinId, null);
        stubTextures(originalSkinId, otherCapeId);

        assertTrue(refresh(player, "Steve", "skin", "other-cape"));

        assertEquals(List.of(new OwnedEntry(player.getPid(), otherCapeId)), capeFirsts());
        assertEquals(1, currentOwners(CosmeticFamily.CAPE, otherCapeId));
    }

    @Test
    void anUnchangedRefreshRecordsNothing() {
        PlayerRow player = existingPlayer("Steve", originalSkinId, originalCapeId);

        assertTrue(refresh(player, "Steve", "skin", "cape"));

        assertTrue(nameLog().isEmpty());
        assertTrue(skinEquips().isEmpty());
        assertTrue(capeFirsts().isEmpty());
    }

    @Test
    void aRolledBackUpdateLeavesNoRecords() {
        PlayerRow player = existingPlayer("OldName", originalSkinId, originalCapeId);
        stubTextures(otherSkinId, otherCapeId);
        // Runs after the events are appended, so a missing rollback would leave them behind.
        doThrow(new IllegalStateException("boom")).when(this.previousUsernameCheckRepository).upsert(anyString(), any());

        assertFalse(refresh(player, "NewName", "other-skin", "other-cape"));

        assertTrue(nameLog().isEmpty());
        assertTrue(skinEquips().isEmpty());
        assertTrue(capeFirsts().isEmpty());
    }

    private PlayerService playerService() {
        PlayerService inner = newPlayerService(null);
        return newPlayerService(transactional(inner));
    }

    private PlayerService newPlayerService(PlayerService self) {
        RefreshPrior refreshPrior = mock(RefreshPrior.class);
        when(refreshPrior.multiplier(anyLong(), anyBoolean())).thenReturn(1.0);
        return new PlayerService(null, this.skinService, this.capeService, this.playerRepository, null, null, null, null,
                refreshHotRepository, null, playerCreateRepository, playerFirstSeenRepository, null, null,
                this.previousUsernameCheckRepository, mock(RecentNameChangeRepository.class), refreshPrior, self, 64, 240, 240);
    }

    private void stubTextures(long skinId, long capeId) {
        when(this.skinService.getOrCreateSkinCached(any())).thenReturn(skin(skinId, "other-skin"));
        when(this.capeService.getOrCreateCapeCached(any())).thenReturn(cape(capeId, "other-cape"));
    }

    /**
     * Refreshes the player to a profile with the given name and textures.
     */
    private boolean refresh(PlayerRow player, String username, String skinTextureId, String capeTextureId) {
        when(this.playerRepository.findByUuidForUpdate(player.getUuid())).thenReturn(Optional.of(player));
        MojangProfileToken token = mock(MojangProfileToken.class);
        when(token.getName()).thenReturn(username);
        when(token.isLegacy()).thenReturn(false);
        when(token.getSkinAndCape()).thenReturn(new Tuple<>(
                new SkinTextureToken("http://textures.minecraft.net/texture/" + skinTextureId, null),
                capeTextureId != null ? new CapeTextureToken("http://textures.minecraft.net/texture/" + capeTextureId) : null));
        DuePlayer due = new DuePlayer(player.getPid(), player.getUuid(), player.getUsername(), false,
                player.getSkin().getId(), player.getSkin().getTextureId(), player.getCape() != null ? player.getCape().getTextureId() : null,
                true, 0, 0, LAST_UPDATED);
        return this.playerService.persistPlayerRefresh(new PlayerService.PlayerUpdate(due, token), new ArrayList<>());
    }

    private PlayerRow existingPlayer(String username, long skinId, Long capeId) {
        PlayerRow player = newPlayer(username, skinId, capeId);
        playerCreateRepository.insertAll(List.of(player), NOW);
        ReflectionTestUtils.setField(player, "pid", pidOf(player));
        clearChangeLogs();
        return player;
    }

    private static PlayerRow newPlayer(String username, long skinId, Long capeId) {
        return new PlayerRow(UUID.randomUUID(), username, false, skin(skinId, "skin"),
                capeId != null ? cape(capeId, "cape") : null, NOW);
    }

    private static SkinRow skin(long id, String textureId) {
        SkinRow skin = new SkinRow();
        skin.setId(id);
        skin.setTextureId(textureId);
        return skin;
    }

    private static CapeRow cape(long id, String textureId) {
        CapeRow cape = new CapeRow();
        cape.setId(id);
        cape.setTextureId(textureId);
        return cape;
    }

    private static long pidOf(PlayerRow player) {
        return jdbc.queryForObject("SELECT pid FROM players WHERE uuid = ?", Long.class, player.getUuid());
    }

    private static long insertTexture(String table, String hexByte) {
        String values = table.equals("skins") ? "(texture_id, model, legacy, first_seen) VALUES (decode(repeat(?, 32), 'hex'), 'DEFAULT', false, now())"
                : "(texture_id, first_seen) VALUES (decode(repeat(?, 32), 'hex'), now())";
        return jdbc.queryForObject("INSERT INTO " + table + " " + values + " RETURNING id", Long.class, hexByte);
    }

    private static void clearChangeLogs() {
        jdbc.update("DELETE FROM player_name_log");
        jdbc.update("DELETE FROM skin_equip_log");
        jdbc.update("DELETE FROM player_skin_first");
        jdbc.update("DELETE FROM player_cape_first");
    }

    private static List<NameEntry> nameLog() {
        return jdbc.query("SELECT pid, name FROM player_name_log ORDER BY id",
                (rows, rowNumber) -> new NameEntry(rows.getLong("pid"), rows.getString("name")));
    }

    private static List<OwnedEntry> skinEquips() {
        return jdbc.query("SELECT pid, skin_id AS id FROM skin_equip_log ORDER BY at, skin_id",
                (rows, rowNumber) -> new OwnedEntry(rows.getLong("pid"), rows.getLong("id")));
    }

    private static List<OwnedEntry> capeFirsts() {
        return jdbc.query("SELECT pid, cape_id AS id FROM player_cape_first ORDER BY pid, cape_id",
                (rows, rowNumber) -> new OwnedEntry(rows.getLong("pid"), rows.getLong("id")));
    }

    private static long currentOwners(CosmeticFamily family, long id) {
        return jdbc.queryForObject("SELECT current_owners FROM cosmetic_read WHERE kind = ? AND id = ?", Long.class, family.code(), id);
    }

    private record NameEntry(long pid, String name) {}

    private record OwnedEntry(long pid, long id) {}

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }
}

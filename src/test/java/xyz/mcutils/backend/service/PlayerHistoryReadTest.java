package xyz.mcutils.backend.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Testcontainers;
import xyz.mcutils.backend.config.AppConfig;
import xyz.mcutils.backend.event.EventPayload.CapePayload;
import xyz.mcutils.backend.event.EventPayload.NamePayload;
import xyz.mcutils.backend.event.EventPayload.SkinPayload;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.event.OutboxEvent;
import xyz.mcutils.backend.model.domain.player.BasicPlayer;
import xyz.mcutils.backend.model.domain.player.FullPlayer;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository;
import xyz.mcutils.backend.repository.postgres.PlayerSubmissionRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Player histories and the unique owner counts embedded in player responses, read from events seeded through
 * the real outbox and relay.
 */
@Testcontainers
class PlayerHistoryReadTest {
    private static final Instant FIRST = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant SECOND = Instant.parse("2026-01-02T00:00:00Z");
    private static final Instant THIRD = Instant.parse("2026-01-03T00:00:00Z");
    private static final Instant FOURTH = Instant.parse("2026-01-04T00:00:00Z");

    private static EventStoreFixture fixture;

	private CosmeticReadRepository cosmeticReadRepository;
    private SkinService skinService;
    private CapeService capeService;
    private PlayerRefreshRepository refreshRepository;
    private PlayerSubmissionRepository submissionRepository;
    private PlayerService playerService;
    private long firstSkinId;
    private long secondSkinId;
    private long capeId;
    private PlayerRow alpha;
    private PlayerRow bravo;
    private PlayerRow charlie;

    @BeforeAll
    static void startStores() {
        fixture = EventStoreFixture.get();
        AppConfig config = new AppConfig();
        ReflectionTestUtils.setField(config, "webPublicUrl", "https://mcutils.xyz");
        AppConfig.INSTANCE = config;
    }

    @BeforeEach
    void seed() {
        fixture.reset();
        this.firstSkinId = fixture.insertSkin("01");
        this.secondSkinId = fixture.insertSkin("02");
        this.capeId = fixture.insertCape("03");
        long alphaPid = fixture.insertPlayer("Alpha", this.firstSkinId);
        long bravoPid = fixture.insertPlayer("Bravo", this.firstSkinId);
        long charliePid = fixture.insertPlayer("Charlie", this.secondSkinId);

        fixture.publish(List.of(
                new OutboxEvent(alphaPid, new SkinPayload(this.firstSkinId, null), FIRST),
                new OutboxEvent(alphaPid, new CapePayload(this.capeId, null), FIRST),
                new OutboxEvent(alphaPid, new NamePayload("Alpha", true), FIRST),
                new OutboxEvent(alphaPid, new SkinPayload(this.secondSkinId, this.firstSkinId), SECOND),
                new OutboxEvent(alphaPid, new SkinPayload(this.firstSkinId, this.secondSkinId), THIRD),
                new OutboxEvent(alphaPid, new CapePayload(null, this.capeId), THIRD),
                new OutboxEvent(alphaPid, new NamePayload("AlphaRenamed", false), FOURTH),
                new OutboxEvent(bravoPid, new SkinPayload(this.firstSkinId, null), FIRST),
                new OutboxEvent(bravoPid, new NamePayload("Bravo", true), FIRST),
                new OutboxEvent(charliePid, new SkinPayload(this.secondSkinId, null), FIRST),
                new OutboxEvent(charliePid, new CapePayload(this.capeId, null), FIRST),
                new OutboxEvent(charliePid, new NamePayload("Charlie", true), FIRST)));

        this.alpha = player(alphaPid, "AlphaRenamed", this.firstSkinId, null);
        this.bravo = player(bravoPid, "Bravo", this.firstSkinId, null);
        this.charlie = player(charliePid, "Charlie", this.secondSkinId, this.capeId);

		this.cosmeticReadRepository = spy(fixture.cosmetics());
        this.skinService = mock(SkinService.class);
        this.capeService = mock(CapeService.class);
        when(this.skinService.getSkinRows(anyCollection())).thenAnswer((invocation) -> {
            java.util.Collection<Long> ids = invocation.getArgument(0);
            return Map.of(this.firstSkinId, skinRow(this.firstSkinId, "a"), this.secondSkinId, skinRow(this.secondSkinId, "b"))
                    .entrySet().stream().filter((entry) -> ids.contains(entry.getKey()))
                    .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        });
        when(this.capeService.getCapeRows(anyCollection())).thenReturn(Map.of(this.capeId, capeRow(this.capeId)));

        PlayerRefreshRepository refreshRepository = mock(PlayerRefreshRepository.class);
        when(refreshRepository.loadStats(anyCollection())).thenAnswer((invocation) -> {
            java.util.Collection<Long> pids = invocation.getArgument(0);
            return pids.stream().collect(java.util.stream.Collectors.toMap(
                    (pid) -> pid, (pid) -> new PlayerRefreshRepository.PlayerStats(FOURTH, 7)));
        });
        this.submissionRepository = mock(PlayerSubmissionRepository.class);
        when(this.submissionRepository.countFor(anyCollection())).thenAnswer((invocation) -> {
            java.util.Collection<Long> pids = invocation.getArgument(0);
            return pids.stream().collect(java.util.stream.Collectors.toMap((pid) -> pid, (pid) -> 3L));
        });
        this.refreshRepository = refreshRepository;
        this.playerService = new PlayerService(null, this.skinService, this.capeService, null,
				fixture.histories(), this.cosmeticReadRepository, refreshRepository, null, null, null, null,
                null, this.submissionRepository, null, null, null, null, null, 64, 240, 240);
    }

    @Test
    void skinHistoryIsOldestFirstWithEachSkinFirstSeenOnce() {
        FullPlayer full = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();

        List<Skin> history = List.copyOf(full.getSkinHistory());
        assertEquals(List.of(this.firstSkinId, this.secondSkinId), history.stream().map(Skin::getId).toList());
        assertEquals(List.of(FIRST, SECOND), history.stream().map(Skin::getFirstSeen).toList());
    }

    @Test
    void capeHistoryDropsTheRemovalAndKeepsTheFirstSeenTime() {
        FullPlayer full = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();

        assertEquals(1, full.getCapeHistory().size());
        assertEquals(FIRST, full.getCapeHistory().iterator().next().getFirstSeen());
    }

    @Test
    void usernameHistoryIsNewestFirstWithTheInitialNameLast() {
        FullPlayer full = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();

        assertEquals(List.of(
                new UsernameHistory("AlphaRenamed", "Alpha", FOURTH),
                new UsernameHistory("Alpha", null, FIRST)), List.copyOf(full.getUsernameHistory()));
    }

	@Test
	void tiedNamesAndLateReEquipsMatchThePerKindResponse() {
		long pid = this.alpha.getPid();
		fixture.publish(List.of(
				new OutboxEvent(pid, new NamePayload("0042", false), FOURTH),
				new OutboxEvent(pid, new NamePayload("123", false), SECOND),
				new OutboxEvent(pid, new SkinPayload(this.secondSkinId, this.firstSkinId), FIRST),
				new OutboxEvent(pid, new CapePayload(this.capeId, null), FOURTH)));
		FullPlayer full = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();
		assertEquals(List.of(this.firstSkinId, this.secondSkinId), full.getSkinHistory().stream().map(Skin::getId).toList());
		assertEquals(List.of(FIRST, FIRST), full.getSkinHistory().stream().map(Skin::getFirstSeen).toList());
		assertEquals(List.of(FIRST), full.getCapeHistory().stream().map(cape -> cape.getFirstSeen()).toList());
		assertEquals(List.of(new UsernameHistory("0042", "AlphaRenamed", FOURTH),
				new UsernameHistory("AlphaRenamed", "123", FOURTH), new UsernameHistory("123", "Alpha", SECOND),
				new UsernameHistory("Alpha", null, FIRST)), List.copyOf(full.getUsernameHistory()));
	}

	@Test
	void snapshotAndCatchUpPreserveTheRelayResponseAndLateNames() {
		FullPlayer before = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();
		fixture.jdbc().execute("TRUNCATE player_history_read");
		fixture.append(List.of(new OutboxEvent(this.alpha.getPid(), new NamePayload("Late", false), SECOND)));
		fixture.backfill();
		fixture.backfill();
		FullPlayer after = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();
		assertEquals(List.copyOf(before.getSkinHistory()), List.copyOf(after.getSkinHistory()));
		assertEquals(List.copyOf(before.getCapeHistory()), List.copyOf(after.getCapeHistory()));
		assertEquals(List.of(new UsernameHistory("AlphaRenamed", "Late", FOURTH),
				new UsernameHistory("Late", "Alpha", SECOND), new UsernameHistory("Alpha", null, FIRST)),
				List.copyOf(after.getUsernameHistory()));
		assertEquals(0, fixture.jdbc().queryForObject("SELECT count(*) FROM event_outbox", Integer.class));
	}

    @Test
    void embeddedUniqueOwnersComeFromOneBulkQueryPerFamily() {
        FullPlayer full = this.playerService.toFullPlayers(List.of(this.alpha)).getFirst();

        assertEquals(2, full.getSkin().getUniqueOwners());
        assertEquals(2, List.copyOf(full.getSkinHistory()).get(1).getUniqueOwners());
        assertEquals(2, full.getCapeHistory().iterator().next().getUniqueOwners());
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.SKIN), anyCollection());
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.CAPE), anyCollection());
		verify(this.cosmeticReadRepository, never()).counts(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void aListOfPlayersSharesTheBulkQueries() {
        List<BasicPlayer> players = this.playerService.toBasicPlayers(List.of(this.alpha, this.bravo, this.charlie));

        assertEquals(List.of(2L, 2L, 2L), players.stream().map((player) -> player.getSkin().getUniqueOwners()).toList());
        assertEquals(2, players.get(2).getCape().getUniqueOwners());
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.SKIN), anyCollection());
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.CAPE), anyCollection());
		clearInvocations(this.cosmeticReadRepository);

        this.playerService.toFullPlayers(List.of(this.alpha, this.charlie));
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.SKIN), anyCollection());
		verify(this.cosmeticReadRepository, times(1)).uniqueOwners(eq(CosmeticFamily.CAPE), anyCollection());
    }

    @Test
    void profileCountersAreReadOncePerListWhateverItsSize() {
        this.playerService.toFullPlayers(List.of(this.alpha, this.bravo, this.charlie));

        verify(this.refreshRepository, times(1)).loadStats(anyCollection());
        verify(this.submissionRepository, times(1)).countFor(anyCollection());
    }

    private static PlayerRow player(long pid, String username, long skinId, Long capeId) {
        PlayerRow player = new PlayerRow(UUID.randomUUID(), username, false, skinRow(skinId, "x"),
                capeId != null ? capeRow(capeId) : null, FIRST);
        ReflectionTestUtils.setField(player, "pid", pid);
        return player;
    }

    private static SkinRow skinRow(long id, String textureId) {
        SkinRow skin = new SkinRow();
        skin.setId(id);
        skin.setTextureId(textureId);
        skin.setFirstSeen(FIRST);
        return skin;
    }

    private static CapeRow capeRow(long id) {
        CapeRow cape = new CapeRow();
        cape.setId(id);
        cape.setTextureId("cape");
        cape.setName("Cape");
        cape.setFirstSeen(FIRST);
        return cape;
    }
}

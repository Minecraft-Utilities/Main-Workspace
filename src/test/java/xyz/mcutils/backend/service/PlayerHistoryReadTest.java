package xyz.mcutils.backend.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import xyz.mcutils.backend.config.AppConfig;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.model.domain.player.BasicPlayer;
import xyz.mcutils.backend.model.domain.player.FullPlayer;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.CosmeticFamily;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.postgres.PlayerFirstSeenRepository;
import xyz.mcutils.backend.repository.postgres.PlayerHistoryRepository;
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
 * Player histories and the unique owner counts embedded in player responses, read from rows seeded through
 * the real Postgres writers.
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
    private TransactionTemplate transactions;
    private PlayerFirstSeenRepository firstSeen;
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
        fixture.jdbc().execute("TRUNCATE player_skin_first, player_cape_first, player_name_log, skin_equip_log");
        this.firstSkinId = fixture.insertSkin("01");
        this.secondSkinId = fixture.insertSkin("02");
        this.capeId = fixture.insertCape("03");
        long alphaPid = fixture.insertPlayer("Alpha", this.firstSkinId);
        long bravoPid = fixture.insertPlayer("Bravo", this.firstSkinId);
        long charliePid = fixture.insertPlayer("Charlie", this.secondSkinId);

        this.transactions = new TransactionTemplate(fixture.transactionManager());
        this.firstSeen = new PlayerFirstSeenRepository(fixture.jdbc());
        this.transactions.executeWithoutResult((status) -> {
            this.firstSeen.onPlayerCreated(alphaPid, this.firstSkinId, null, "Alpha", FIRST);
            this.firstSeen.onCapeChanged(alphaPid, null, this.capeId, FIRST);
            this.firstSeen.onSkinChanged(alphaPid, this.firstSkinId, this.secondSkinId, SECOND);
            this.firstSeen.onSkinChanged(alphaPid, this.secondSkinId, this.firstSkinId, THIRD);
            this.firstSeen.onCapeChanged(alphaPid, this.capeId, null, THIRD);
            this.firstSeen.onNameChanged(alphaPid, "AlphaRenamed", FOURTH);
            this.firstSeen.onPlayerCreated(bravoPid, this.firstSkinId, null, "Bravo", FIRST);
            this.firstSeen.onPlayerCreated(charliePid, this.secondSkinId, this.capeId, "Charlie", FIRST);
        });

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
				new PlayerHistoryRepository(fixture.jdbc()), this.cosmeticReadRepository, refreshRepository, null, null, null, null,
                null, this.submissionRepository, null, null, null, null, 64, 240, 240);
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
	void aNameThatComesBackStaysInTheLogAndPointsAtItsPredecessor() {
		long bravoPid = this.bravo.getPid();
		this.transactions.executeWithoutResult((status) -> {
			this.firstSeen.onNameChanged(bravoPid, "BravoTwo", SECOND);
			this.firstSeen.onNameChanged(bravoPid, "Bravo", THIRD);
		});
		FullPlayer full = this.playerService.toFullPlayers(List.of(this.bravo)).getFirst();
		assertEquals(List.of(
				new UsernameHistory("Bravo", "BravoTwo", THIRD),
				new UsernameHistory("BravoTwo", "Bravo", SECOND),
				new UsernameHistory("Bravo", null, FIRST)), List.copyOf(full.getUsernameHistory()));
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

package xyz.mcutils.backend.repository.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * First-seen, owner-count, log and stats effects against the real migrated schema.
 */
@Testcontainers
class PlayerFirstSeenRepositoryTest {
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
	private static final short SKIN = CosmeticFamily.SKIN.code();
	private static final short CAPE_KIND = CosmeticFamily.CAPE.code();
	private static final long PID = 7;
	private static final long OTHER_PID = 8;
	private static final long SKIN_A = 101;
	private static final long SKIN_B = 102;
	private static final long CAPE = 201;
	private static final Instant T0 = Instant.parse("2026-06-01T12:00:00Z");

	private static JdbcTemplate jdbc;
	private static TransactionTemplate transactions;
	private static PlayerFirstSeenRepository repository;

	@BeforeAll
	static void migrate() {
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
		transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
		repository = new PlayerFirstSeenRepository(jdbc);
	}

	@AfterAll
	static void stop() {
		POSTGRES.stop();
	}

	@BeforeEach
	void clean() {
		for (String table : List.of("player_skin_first", "player_cape_first", "player_name_log", "skin_equip_log",
				"stats_minutely", "cosmetic_read")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("UPDATE stats_totals SET players = 0, skins = 0, capes = 0, name_changes = 0");
	}

	@Test
	void aReplayedSkinEquipChangesNothing() {
		inTransaction(() -> {
			repository.onSkinChanged(PID, null, SKIN_A, T0);
			repository.onSkinChanged(PID, null, SKIN_A, T0);
		});

		assertEquals(1, uniqueOwners(SKIN, SKIN_A));
		assertEquals(1, currentOwners(SKIN, SKIN_A));
		assertEquals(1, count("skin_equip_log"));
		assertEquals(1, totals("skins"));
	}

	@Test
	void reEquippingAnEarlierSkinRestoresItsCurrentOwnerCount() {
		inTransaction(() -> {
			repository.onSkinChanged(PID, null, SKIN_A, T0);
			repository.onSkinChanged(PID, SKIN_A, SKIN_B, T0.plusSeconds(60));
			repository.onSkinChanged(PID, SKIN_B, SKIN_A, T0.plusSeconds(120));
		});

		assertEquals(1, currentOwners(SKIN, SKIN_A));
		assertEquals(0, currentOwners(SKIN, SKIN_B));
		assertEquals(1, uniqueOwners(SKIN, SKIN_A));
		assertEquals(1, uniqueOwners(SKIN, SKIN_B));
		assertEquals(PID, firstPid(SKIN, SKIN_A));
		assertEquals(3, count("skin_equip_log"));
		assertEquals(2, count("player_skin_first"));
		assertEquals(2, totals("skins"));
	}

	@Test
	void removingACapeLowersOnlyItsCurrentOwners() {
		inTransaction(() -> repository.onCapeChanged(PID, null, CAPE, T0));
		inTransaction(() -> repository.onCapeChanged(PID, CAPE, null, T0.plusSeconds(60)));

		assertEquals(0, currentOwners(CAPE_KIND, CAPE));
		assertEquals(1, uniqueOwners(CAPE_KIND, CAPE));
		assertEquals(PID, firstPid(CAPE_KIND, CAPE));
		assertEquals(1, count("player_cape_first"));
		assertEquals(1, totals("capes"));
	}

	@Test
	void firstOwnerFollowsTheEarliestSightingNotTheArrivalOrder() {
		inTransaction(() -> {
			repository.onSkinChanged(OTHER_PID, null, SKIN_A, T0.plusSeconds(60));
			repository.onSkinChanged(PID, null, SKIN_A, T0);
		});

		assertEquals(2, uniqueOwners(SKIN, SKIN_A));
		assertEquals(2, currentOwners(SKIN, SKIN_A));
		assertEquals(PID, firstPid(SKIN, SKIN_A));
	}

	@Test
	void aPlayerCreationRecordsItsNameSkinAndCapeOnce() {
		inTransaction(() -> {
			repository.onPlayerCreated(PID, SKIN_A, CAPE, "Steve", T0);
			repository.onPlayerCreated(PID, SKIN_A, CAPE, "Steve", T0);
		});

		assertEquals(1, count("player_name_log"));
		assertEquals(1, totals("players"));
		assertEquals(1, totals("skins"));
		assertEquals(1, totals("capes"));
		assertEquals(1, currentOwners(SKIN, SKIN_A));
		assertEquals(1, currentOwners(CAPE_KIND, CAPE));
	}

	@Test
	void aRepeatedNameIsAppendedAndCountsAsANameChange() {
		inTransaction(() -> {
			repository.onNameChanged(PID, "Steve", T0);
			repository.onNameChanged(PID, "Alex", T0.plusSeconds(60));
			repository.onNameChanged(PID, "Steve", T0.plusSeconds(120));
			repository.onNameChanged(PID, "Steve", T0.plusSeconds(120));
		});

		assertEquals(3, count("player_name_log"));
		assertEquals(1, totals("players"));
		assertEquals(2, totals("name_changes"));
	}

	@Test
	void minuteCountersUseTheMinuteOfTheChange() {
		inTransaction(() -> {
			repository.onSkinChanged(PID, null, SKIN_A, T0.plusSeconds(5));
			repository.onSkinChanged(OTHER_PID, null, SKIN_A, T0.plusSeconds(50));
		});

		assertEquals(2, jdbc.queryForObject("SELECT skins FROM stats_minutely WHERE minute = ?", Long.class,
				OffsetDateTime.ofInstant(T0, ZoneOffset.UTC)));
	}

	@Test
	void concurrentChangesForOnePlayerApplyOnce() throws Exception {
		List<Future<?>> futures = runConcurrently(8, index -> repository.onSkinChanged(PID, null, SKIN_A, T0));

		awaitAll(futures);
		assertEquals(1, uniqueOwners(SKIN, SKIN_A));
		assertEquals(1, currentOwners(SKIN, SKIN_A));
		assertEquals(1, count("skin_equip_log"));
		assertEquals(1, totals("skins"));
	}

	@Test
	void concurrentPlayersOnOneSkinCountEachOwnerOnce() throws Exception {
		List<Future<?>> futures = runConcurrently(8, index -> repository.onSkinChanged(1000 + index, null, SKIN_A,
				T0.plusSeconds(index)));

		awaitAll(futures);
		assertEquals(8, uniqueOwners(SKIN, SKIN_A));
		assertEquals(8, currentOwners(SKIN, SKIN_A));
		assertEquals(8, totals("skins"));
	}

	@Test
	void concurrentSwapsBetweenTwoSkinsKeepCurrentOwnersConsistent() throws Exception {
		for (long pid = 1000; pid < 1008; pid++) {
			long playerPid = pid;
			inTransaction(() -> repository.onSkinChanged(playerPid, null, SKIN_A, T0));
		}

		List<Future<?>> futures = runConcurrently(8, index -> {
			long playerPid = 1000 + index;
			repository.onSkinChanged(playerPid, SKIN_A, SKIN_B, T0.plusSeconds(60));
			repository.onSkinChanged(playerPid, SKIN_B, SKIN_A, T0.plusSeconds(120));
		});

		awaitAll(futures);
		assertEquals(8, currentOwners(SKIN, SKIN_A));
		assertEquals(0, currentOwners(SKIN, SKIN_B));
	}

	private static void inTransaction(Runnable change) {
		transactions.executeWithoutResult(status -> change.run());
	}

	private static List<Future<?>> runConcurrently(int threadCount, ConcurrentChange change) {
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		List<Future<?>> futures = new ArrayList<>();
		try {
			for (int index = 0; index < threadCount; index++) {
				int threadIndex = index;
				futures.add(executor.submit(() -> inTransaction(() -> change.apply(threadIndex))));
			}
		} finally {
			executor.shutdown();
		}
		return futures;
	}

	private static void awaitAll(List<Future<?>> futures) throws Exception {
		for (Future<?> future : futures) {
			future.get();
		}
	}

	private static long count(String table) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
	}

	private static long totals(String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM stats_totals", Long.class);
	}

	private static long uniqueOwners(short kind, long id) {
		return cosmetic(kind, id, "unique_owners");
	}

	private static long currentOwners(short kind, long id) {
		return cosmetic(kind, id, "current_owners");
	}

	private static long cosmetic(short kind, long id, String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM cosmetic_read WHERE kind = ? AND id = ?", Long.class,
				kind, id);
	}

	private static long firstPid(short kind, long id) {
		return jdbc.queryForObject("SELECT first_pid FROM cosmetic_read WHERE kind = ? AND id = ?", Long.class,
				kind, id);
	}

	@FunctionalInterface
	private interface ConcurrentChange {
		void apply(int index);
	}
}

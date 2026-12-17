package xyz.mcutils.backend.repository.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import xyz.mcutils.backend.repository.postgres.StatsRepository.Rates;
import xyz.mcutils.backend.repository.postgres.StatsRepository.Totals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Totals and window rates against the real migrated schema.
 */
@Testcontainers
class StatsRepositoryTest {
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
	private static final Instant NOW = Instant.parse("2026-06-01T12:30:30Z");

	private static JdbcTemplate jdbc;
	private static StatsRepository repository;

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
		repository = new StatsRepository(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@AfterAll
	static void stop() {
		POSTGRES.stop();
	}

	@BeforeEach
	void empty() {
		jdbc.update("DELETE FROM stats_minutely");
		jdbc.update("UPDATE stats_totals SET players = 0, skins = 0, capes = 0, name_changes = 0 WHERE id = 1");
	}

	@Test
	void totalsReadTheCounterRow() {
		jdbc.update("UPDATE stats_totals SET players = 10, skins = 20, capes = 30, name_changes = 40 WHERE id = 1");

		assertEquals(new Totals(10, 20, 30, 40), repository.snapshot().totals());
	}

	@Test
	void ratesAverageTheLastSixtyCompleteMinutes() {
		insertMinute("2026-06-01 11:29:00", 1000, 1000, 1000, 1000);
		insertMinute("2026-06-01 11:30:00", 36, 0, 0, 0);
		insertMinute("2026-06-01 12:29:00", 60, 120, 36, 360);
		insertMinute("2026-06-01 12:30:00", 500, 500, 500, 500);

		assertEquals(new Rates(96 / 3600.0, 120 / 3600.0, 36 / 3600.0, 360 / 3600.0), repository.snapshot().rates());
	}

	@Test
	void ratesAreZeroWithoutRowsInTheWindow() {
		assertEquals(new Rates(0, 0, 0, 0), repository.snapshot().rates());
	}

	@Test
	void trimDropsOnlyMinutesBeforeTheCutoff() {
		insertMinute("2026-06-01 11:00:00", 1, 0, 0, 0);
		insertMinute("2026-06-01 12:00:00", 2, 0, 0, 0);
		insertMinute("2026-06-01 12:01:00", 3, 0, 0, 0);

		assertEquals(1, repository.trimMinutesBefore(Instant.parse("2026-06-01T12:00:00Z")));
		assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM stats_minutely", Long.class));
	}

	private static void insertMinute(String minute, long players, long skins, long capes, long nameChanges) {
		jdbc.update("INSERT INTO stats_minutely (minute, players, skins, capes, name_changes) VALUES (?::timestamptz, ?, ?, ?, ?)",
				minute + "+00", players, skins, capes, nameChanges);
	}
}

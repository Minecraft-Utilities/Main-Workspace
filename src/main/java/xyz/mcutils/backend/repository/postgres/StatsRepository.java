package xyz.mcutils.backend.repository.postgres;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * All-time totals and recent growth rates of tracked players, skins, capes and name changes. The counters are
 * written at the change sites by {@link PlayerFirstSeenRepository}.
 */
@Repository
public class StatsRepository {
	private static final long WINDOW_MINUTES = 60;
	private static final long WINDOW_SECONDS = WINDOW_MINUTES * 60;

	/**
	 * The window is a range on the minute primary key, so it reads at most {@value #WINDOW_MINUTES} rows.
	 */
	private static final String SNAPSHOT = """
			SELECT t.players AS total_players, t.skins AS total_skins,
				t.capes AS total_capes, t.name_changes AS total_name_changes,
				r.players AS recent_players, r.skins AS recent_skins,
				r.capes AS recent_capes, r.name_changes AS recent_name_changes
			FROM stats_totals AS t
			CROSS JOIN (
				SELECT COALESCE(SUM(players), 0)::bigint AS players, COALESCE(SUM(skins), 0)::bigint AS skins,
					COALESCE(SUM(capes), 0)::bigint AS capes, COALESCE(SUM(name_changes), 0)::bigint AS name_changes
				FROM stats_minutely
				WHERE minute >= ? AND minute < ?
			) AS r
			WHERE t.id = 1
			""";
	private static final String TRIM_MINUTELY = "DELETE FROM stats_minutely WHERE minute < ?";

	private final JdbcTemplate jdbc;
	private final Clock clock;

	@Autowired
	public StatsRepository(JdbcTemplate jdbc) {
		this(jdbc, Clock.systemUTC());
	}

	StatsRepository(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	public record Totals(long players, long skins, long capes, long nameChanges) {}

	/**
	 * Events per second, averaged over the window described on {@link #snapshot()}.
	 */
	public record Rates(double players, double skins, double capes, double nameChanges) {}

	/**
	 * Totals and rates read together, so the two always describe the same instant.
	 */
	public record Snapshot(Totals totals, Rates rates) {}

	/**
	 * Reads the totals and the rates in one statement. The rates are the mean over the last
	 * {@value #WINDOW_MINUTES} complete minutes: the counters of the minutes from {@code now - 60 min} up to,
	 * but excluding, the minute that is still filling, divided by {@value #WINDOW_SECONDS} seconds. A minute
	 * without events has no row, so it counts as zero rather than shrinking the window.
	 */
	public Snapshot snapshot() {
		Instant currentMinute = this.clock.instant().truncatedTo(ChronoUnit.MINUTES);
		OffsetDateTime from = currentMinute.minus(WINDOW_MINUTES, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC);
		OffsetDateTime to = currentMinute.atOffset(ZoneOffset.UTC);
		return this.jdbc.queryForObject(SNAPSHOT, (resultSet, rowNumber) -> new Snapshot(
				new Totals(resultSet.getLong("total_players"), resultSet.getLong("total_skins"),
						resultSet.getLong("total_capes"), resultSet.getLong("total_name_changes")),
				new Rates(
						perSecond(resultSet.getLong("recent_players")),
						perSecond(resultSet.getLong("recent_skins")),
						perSecond(resultSet.getLong("recent_capes")),
						perSecond(resultSet.getLong("recent_name_changes")))), from, to);
	}

	/**
	 * Drops the minute rows older than the cutoff. Returns how many rows were removed.
	 */
	public int trimMinutesBefore(Instant cutoff) {
		return this.jdbc.update(TRIM_MINUTELY, cutoff.atOffset(ZoneOffset.UTC));
	}

	private static double perSecond(long total) {
		return (double) total / WINDOW_SECONDS;
	}
}

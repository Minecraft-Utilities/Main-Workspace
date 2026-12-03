package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.time.Clock;
import java.util.Map;

/**
 * All-time totals and recent growth rates of tracked players, skins, capes and name changes.
 */
@Repository
public class StatsRepository {
    private static final long WINDOW_MINUTES = 60;
    private static final long SECONDS_PER_MINUTE = 60;
    private static final long WINDOW_SECONDS = WINDOW_MINUTES * SECONDS_PER_MINUTE;

    private final Client client;
    private final Clock clock;

    @Autowired
    public StatsRepository(Client client) {
        this(client, Clock.systemUTC());
    }

    StatsRepository(Client client, Clock clock) {
        this.client = client;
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
     * Reads the totals and the rates in one query. The totals sum the unmerged delta rows, so they are
     * exact before a background merge. The rates are the mean over the last {@value #WINDOW_MINUTES}
     * complete minutes: the counters of the minutes from {@code now - 60 min} up to, but excluding, the
     * minute that is still filling, divided by {@value #WINDOW_SECONDS} seconds. A minute without events
     * has no row, so it counts as zero rather than shrinking the window. The window is a range on the
     * table's key, at most 60 rows once rows of the same minute are summed.
     */
    public Snapshot snapshot() {
        long currentMinute = Math.floorDiv(this.clock.instant().getEpochSecond(), SECONDS_PER_MINUTE) * SECONDS_PER_MINUTE;
        GenericRecord row = ClickHouseQueryTimer.time("stats", () -> this.client.queryAll("""
                SELECT
                    totals.players AS total_players, totals.skins AS total_skins,
                    totals.capes AS total_capes, totals.name_changes AS total_name_changes,
                    recent.players AS recent_players, recent.skins AS recent_skins,
                    recent.capes AS recent_capes, recent.name_changes AS recent_name_changes
                FROM (
                    SELECT sum(players) AS players, sum(skins) AS skins, sum(capes) AS capes, sum(name_changes) AS name_changes
                    FROM stats_totals
                ) AS totals
                CROSS JOIN (
                    SELECT sum(players) AS players, sum(skins) AS skins, sum(capes) AS capes, sum(name_changes) AS name_changes
                    FROM stats_minutely
                    WHERE minute >= toDateTime({from:UInt32}, 'UTC') AND minute < toDateTime({to:UInt32}, 'UTC')
                ) AS recent
                """, Map.of("from", currentMinute - WINDOW_SECONDS, "to", currentMinute)).getFirst());
        return new Snapshot(
                new Totals(row.getLong("total_players"), row.getLong("total_skins"),
                        row.getLong("total_capes"), row.getLong("total_name_changes")),
                new Rates(
                        perSecond(row.getLong("recent_players")),
                        perSecond(row.getLong("recent_skins")),
                        perSecond(row.getLong("recent_capes")),
                        perSecond(row.getLong("recent_name_changes"))));
    }

    private static double perSecond(long total) {
        return (double) total / WINDOW_SECONDS;
    }
}

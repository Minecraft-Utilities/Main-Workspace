package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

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
     * Events per second, averaged over the window described on {@link #rates()}.
     */
    public record Rates(double players, double skins, double capes, double nameChanges) {}

    /**
     * Sums the unmerged delta rows, so the totals are exact before a background merge.
     */
    public Totals totals() {
        GenericRecord row = this.client.queryAll("""
                SELECT sum(players) AS players, sum(skins) AS skins, sum(capes) AS capes, sum(name_changes) AS name_changes
                FROM stats_totals
                """).getFirst();
        return new Totals(row.getLong("players"), row.getLong("skins"), row.getLong("capes"), row.getLong("name_changes"));
    }

    /**
     * The mean rate over the last {@value #WINDOW_MINUTES} complete minutes: the counters of the minutes
     * from {@code now - 60 min} up to, but excluding, the minute that is still filling, divided by
     * {@value #WINDOW_SECONDS} seconds. A minute without events has no row, so it counts as zero
     * rather than shrinking the window. The window is a range on the table's key, at most 60 rows
     * once rows of the same minute are summed.
     */
    public Rates rates() {
        long currentMinute = Math.floorDiv(this.clock.instant().getEpochSecond(), SECONDS_PER_MINUTE) * SECONDS_PER_MINUTE;
        GenericRecord row = this.client.queryAll("""
                SELECT sum(players) AS players, sum(skins) AS skins, sum(capes) AS capes, sum(name_changes) AS name_changes
                FROM stats_minutely
                WHERE minute >= toDateTime({from:UInt32}, 'UTC') AND minute < toDateTime({to:UInt32}, 'UTC')
                """, Map.of("from", currentMinute - WINDOW_SECONDS, "to", currentMinute)).getFirst();
        return new Rates(
                perSecond(row.getLong("players")),
                perSecond(row.getLong("skins")),
                perSecond(row.getLong("capes")),
                perSecond(row.getLong("name_changes")));
    }

    private static double perSecond(long total) {
        return (double) total / WINDOW_SECONDS;
    }
}

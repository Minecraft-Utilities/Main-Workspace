package xyz.mcutils.backend.repository.postgres;

import org.jetbrains.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.common.PlayerRefreshSchedule;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Access to {@code refresh_hot}, the per-player schedules of the players that are checked on their own
 * interval. Every other player is cold and is covered by the sweep in {@link RefreshSweepRepository}.
 * <p>
 * Batch writes apply rows in pid order so overlapping batches take row locks in the same order.
 */
@Repository
public class RefreshHotRepository {
    private static final Duration CLAIM_LEASE = PlayerRefreshSchedule.FAILURE_BACKOFF;

    private static final String CLAIM_SQL = """
            UPDATE refresh_hot SET next_refresh_at = :lease
            WHERE pid IN (
                SELECT pid FROM refresh_hot
                WHERE %s
                ORDER BY next_refresh_at
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
            )
            RETURNING pid
            """;

    private final JdbcClient jdbc;
    private final RefreshHotRowRepository rowRepository;

    public RefreshHotRepository(JdbcClient jdbc, RefreshHotRowRepository rowRepository) {
        this.jdbc = jdbc;
        this.rowRepository = rowRepository;
    }

    /**
     * A hot player's schedule as loaded for an on-demand refresh.
     *
     * @param viewedUntil when the player stops counting as viewed, or null if it never has been
     */
    public record HotState(
            double changeCount,
            double observedDays,
            Instant lastUpdated,
            Instant nextRefreshAt,
            @Nullable Instant viewedUntil
    ) {}

    /**
     * The schedule to write for one refreshed player.
     */
    public record ScheduleUpdate(long pid, Instant nextRefreshAt, double changeCount, double observedDays, Instant lastUpdated) {}

    /**
     * Claims up to {@code limit} due hot players, most overdue first, by pushing their {@code next_refresh_at}
     * a lease ahead in the same statement. Rows another claim holds a lock on are skipped, so two instances
     * never take the same player. Callers must give every returned player a new schedule, success or failure
     * backoff; a crashed instance's players come due again once the lease runs out.
     */
    @Transactional
    public List<Long> claimDue(Instant now, int limit) {
        return this.jdbc.sql(CLAIM_SQL.formatted("next_refresh_at < :now"))
                .param("now", toOffset(now))
                .param("lease", toOffset(now.plus(CLAIM_LEASE)))
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /**
     * Claims up to {@code limit} hot players that are not due yet but have gone at least
     * {@link PlayerRefreshSchedule#MIN_INTERVAL} without a refresh, soonest scheduled first. Used to put spare
     * capacity into hot players ahead of their schedule; the claim lease works exactly as in {@link #claimDue}.
     */
    @Transactional
    public List<Long> claimEarly(Instant now, int limit) {
        return this.jdbc.sql(CLAIM_SQL.formatted("next_refresh_at >= :now AND last_updated <= :earliest"))
                .param("now", toOffset(now))
                .param("earliest", toOffset(now.minus(PlayerRefreshSchedule.MIN_INTERVAL)))
                .param("lease", toOffset(now.plus(CLAIM_LEASE)))
                .param("limit", limit)
                .query(Long.class)
                .list();
    }

    /**
     * Returns the player's schedule only when it is viewed and due, which is the condition for refreshing it
     * on demand instead of waiting for the background loop.
     */
    @Transactional(readOnly = true)
    public Optional<HotState> findViewedAndDue(long pid, Instant now) {
        return this.rowRepository.findByPidAndViewedUntilAfterAndNextRefreshAtBefore(pid, now, now)
                .map(row -> new HotState(row.getChangeCount(), row.getObservedDays(), row.getLastUpdated(), row.getNextRefreshAt(), row.getViewedUntil()));
    }

    /**
     * Starts players hot with no change evidence and a first check one base interval away. Players that
     * already have a row keep it.
     */
    @Transactional
    public void insertNew(Collection<Long> pids, Instant now) {
        if (pids.isEmpty()) {
            return;
        }
        long[] sorted = pids.stream().mapToLong(Long::longValue).sorted().toArray();
        this.jdbc.sql("""
                        INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at)
                        SELECT unnest(:pids::bigint[]), 0, 0, :now, :next
                        ON CONFLICT (pid) DO NOTHING
                        """)
                .param("pids", sorted)
                .param("now", toOffset(now))
                .param("next", toOffset(now.plus(PlayerRefreshSchedule.BASE_INTERVAL)))
                .update();
    }

    /**
     * Keeps the player hot until at least {@code until}. A player without a row joins the hot tier with the
     * evidence a cold player has: no changes, and a last check dated to when the sweep last covered it (or its
     * first sighting), so the first refresh counts the whole unobserved gap. The expiry is never shortened.
     */
    @Transactional
    public void markViewed(long pid, Instant now, Instant until) {
        this.jdbc.sql("""
                        INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until)
                        SELECT p.pid, 0, 0, GREATEST(%s, p.first_seen), :next, :until
                        FROM players p WHERE p.pid = :pid
                        ON CONFLICT (pid) DO UPDATE SET viewed_until = GREATEST(refresh_hot.viewed_until, excluded.viewed_until)
                        """.formatted(RefreshSweepRepository.lastPassedSql(":pid")))
                .param("pid", pid)
                .param("next", toOffset(now.plus(PlayerRefreshSchedule.BASE_INTERVAL)))
                .param("until", toOffset(until))
                .update();
    }

    /**
     * Writes schedules for players that changed. A cold player that changed becomes hot here; a hot player
     * keeps its {@code viewed_until}.
     */
    @Transactional
    public void upsertSchedules(Collection<ScheduleUpdate> updates) {
        if (updates.isEmpty()) {
            return;
        }
        ScheduleArrays arrays = ScheduleArrays.of(updates);
        this.jdbc.sql("""
                        INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at)
                        SELECT v.pid, v.counts, v.observed, to_timestamp(v.updated / 1000.0), to_timestamp(v.next / 1000.0)
                        FROM unnest(:pids::bigint[], :counts::float8[], :observed::float8[], :updated::bigint[], :next::bigint[])
                             AS v(pid, counts, observed, updated, next)
                        ON CONFLICT (pid) DO UPDATE SET
                            change_count = excluded.change_count,
                            observed_days = excluded.observed_days,
                            last_updated = excluded.last_updated,
                            next_refresh_at = excluded.next_refresh_at
                        """)
                .param("pids", arrays.pids())
                .param("counts", arrays.counts())
                .param("observed", arrays.observed())
                .param("updated", arrays.updated())
                .param("next", arrays.next())
                .update();
    }

    /**
     * Writes schedules for hot players whose check found nothing, then demotes those whose evidence fell
     * below {@link PlayerRefreshSchedule#HOT_CHANGE_THRESHOLD} and whose viewing has lapsed back to the sweep.
     */
    @Transactional
    public void recordUnchanged(Collection<ScheduleUpdate> updates, Instant now) {
        if (updates.isEmpty()) {
            return;
        }
        ScheduleArrays arrays = ScheduleArrays.of(updates);
        this.jdbc.sql("""
                        UPDATE refresh_hot h
                        SET change_count = v.counts,
                            observed_days = v.observed,
                            last_updated = to_timestamp(v.updated / 1000.0),
                            next_refresh_at = to_timestamp(v.next / 1000.0)
                        FROM unnest(:pids::bigint[], :counts::float8[], :observed::float8[], :updated::bigint[], :next::bigint[])
                             AS v(pid, counts, observed, updated, next)
                        WHERE h.pid = v.pid
                        """)
                .param("pids", arrays.pids())
                .param("counts", arrays.counts())
                .param("observed", arrays.observed())
                .param("updated", arrays.updated())
                .param("next", arrays.next())
                .update();
        this.jdbc.sql("""
                        DELETE FROM refresh_hot
                        WHERE pid = ANY(:pids::bigint[])
                          AND change_count < :threshold
                          AND (viewed_until IS NULL OR viewed_until <= :now)
                        """)
                .param("pids", arrays.pids())
                .param("threshold", PlayerRefreshSchedule.HOT_CHANGE_THRESHOLD)
                .param("now", toOffset(now))
                .update();
    }

    /**
     * Pushes failed hot players back by {@code nextRefreshAt}. Cold players have no row, so a failed cold
     * check is simply retried by the next pass of the sweep.
     */
    @Transactional
    public void bumpFailures(Collection<Long> pids, Instant nextRefreshAt) {
        if (pids.isEmpty()) {
            return;
        }
        this.jdbc.sql("UPDATE refresh_hot SET next_refresh_at = :next WHERE pid = ANY(:pids::bigint[])")
                .param("next", toOffset(nextRefreshAt))
                .param("pids", pids.stream().mapToLong(Long::longValue).sorted().toArray())
                .update();
    }

    private record ScheduleArrays(long[] pids, double[] counts, double[] observed, long[] updated, long[] next) {
        static ScheduleArrays of(Collection<ScheduleUpdate> updates) {
            List<ScheduleUpdate> sorted = updates.stream()
                    .sorted(Comparator.comparingLong(ScheduleUpdate::pid))
                    .toList();
            int size = sorted.size();
            long[] pids = new long[size];
            double[] counts = new double[size];
            double[] observed = new double[size];
            long[] updated = new long[size];
            long[] next = new long[size];
            for (int i = 0; i < size; i++) {
                ScheduleUpdate update = sorted.get(i);
                pids[i] = update.pid();
                counts[i] = update.changeCount();
                observed[i] = update.observedDays();
                updated[i] = update.lastUpdated().toEpochMilli();
                next[i] = update.nextRefreshAt().toEpochMilli();
            }
            return new ScheduleArrays(pids, counts, observed, updated, next);
        }
    }

    private static OffsetDateTime toOffset(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

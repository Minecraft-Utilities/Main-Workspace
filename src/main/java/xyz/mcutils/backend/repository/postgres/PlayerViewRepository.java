package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.mcutils.backend.leaderboard.impl.player.monthlyviews.MonthlyViewsLeaderboard;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

/**
 * Stores which IPs viewed which player and keeps {@code player_monthly_views} equal to the number of
 * those rows, so a profile or leaderboard read is a single-row lookup.
 */
@Repository
public class PlayerViewRepository {
    private static final String UPSERT_IP = """
            INSERT INTO player_view_ips (pid, ip_hash, counted_at) VALUES (:pid, :ip_hash, :now)
            ON CONFLICT (pid, ip_hash) DO UPDATE SET counted_at = excluded.counted_at
                WHERE player_view_ips.counted_at <= :cutoff
            RETURNING (xmax = 0) AS inserted
            """;

    private static final String INCREMENT_VIEWS = """
            INSERT INTO player_monthly_views (pid, views) VALUES (:pid, 1)
            ON CONFLICT (pid) DO UPDATE SET views = player_monthly_views.views + 1
            """;

    // The row lock is taken inside the delete, so a renewal that commits first fails the counted_at
    // recheck and a renewal that comes later inserts a fresh row.
    private static final String DELETE_EXPIRED = """
            WITH expired AS (
                SELECT pid, ip_hash FROM player_view_ips
                WHERE counted_at <= :cutoff
                ORDER BY counted_at
                LIMIT :batch_size
                FOR UPDATE SKIP LOCKED
            )
            DELETE FROM player_view_ips ips
            USING expired
            WHERE ips.pid = expired.pid AND ips.ip_hash = expired.ip_hash AND ips.counted_at <= :cutoff
            RETURNING ips.pid
            """;

    private static final String LOCK_COUNTERS = """
            SELECT pid FROM player_monthly_views WHERE pid = ANY(:pids::bigint[]) ORDER BY pid FOR UPDATE
            """;

    private static final String DELETE_ZEROED_COUNTERS = """
            DELETE FROM player_monthly_views counter
            USING unnest(:pids::bigint[], :amounts::integer[]) AS expired(pid, amount)
            WHERE counter.pid = expired.pid AND counter.views <= expired.amount
            """;

    private static final String DECREMENT_COUNTERS = """
            UPDATE player_monthly_views counter SET views = counter.views - expired.amount
            FROM unnest(:pids::bigint[], :amounts::integer[]) AS expired(pid, amount)
            WHERE counter.pid = expired.pid AND counter.views > expired.amount
            """;

    /**
     * What a view did to the stored state.
     */
    public enum ViewResult {
        /** First view from this IP inside the window; the player's count went up by one. */
        COUNTED,
        /** The IP's previous view had left the window but not yet been expired, so its row was renewed and the count is unchanged. */
        RENEWED,
        /** The IP already counted inside the window; nothing changed. */
        DUPLICATE
    }

    private final JdbcClient jdbc;
    private final RefreshHotRepository refreshHotRepository;
    private final TransactionTemplate transactions;

    public PlayerViewRepository(JdbcClient jdbc, RefreshHotRepository refreshHotRepository, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.refreshHotRepository = refreshHotRepository;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * Records one view and, unless the IP already counted inside the window, keeps the player in the hot
     * refresh set for another window. All writes share one transaction.
     */
    public ViewResult recordView(long pid, byte[] ipHash, Instant now) {
        return this.transactions.execute(status -> {
            Boolean inserted = this.jdbc.sql(UPSERT_IP)
                    .param("pid", pid)
                    .param("ip_hash", ipHash)
                    .param("now", toOffset(now))
                    .param("cutoff", toOffset(now.minus(MonthlyViewsLeaderboard.VIEW_WINDOW)))
                    .query(Boolean.class)
                    .optional()
                    .orElse(null);
            if (inserted == null) {
                return ViewResult.DUPLICATE;
            }
            if (inserted) {
                this.jdbc.sql(INCREMENT_VIEWS).param("pid", pid).update();
            }
            this.refreshHotRepository.markViewed(pid, now.plus(MonthlyViewsLeaderboard.VIEW_WINDOW));
            return inserted ? ViewResult.COUNTED : ViewResult.RENEWED;
        });
    }

    /**
     * Deletes up to {@code batchSize} views older than the window and takes them off the players' counts
     * in the same transaction. Counters that reach zero are deleted.
     *
     * @return how many views were expired
     */
    public int expire(Instant now, int batchSize) {
        Integer expired = this.transactions.execute(status -> {
            List<Long> expiredPids = this.jdbc.sql(DELETE_EXPIRED)
                    .param("cutoff", toOffset(now.minus(MonthlyViewsLeaderboard.VIEW_WINDOW)))
                    .param("batch_size", batchSize)
                    .query(Long.class)
                    .list();
            if (expiredPids.isEmpty()) {
                return 0;
            }
            long[] pids = expiredPids.stream().distinct().sorted().mapToLong(Long::longValue).toArray();
            int[] amounts = new int[pids.length];
            for (long pid : expiredPids) {
                amounts[Arrays.binarySearch(pids, pid)]++;
            }
            // Later statements take fresh snapshots, so with the counters locked a concurrent increment or
            // another expiry batch cannot slip between the zero check and the decrement.
            this.jdbc.sql(LOCK_COUNTERS).param("pids", pids).query(Long.class).list();
            this.jdbc.sql(DELETE_ZEROED_COUNTERS).param("pids", pids).param("amounts", amounts).update();
            this.jdbc.sql(DECREMENT_COUNTERS).param("pids", pids).param("amounts", amounts).update();
            return expiredPids.size();
        });
        return expired != null ? expired : 0;
    }

    private static OffsetDateTime toOffset(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}

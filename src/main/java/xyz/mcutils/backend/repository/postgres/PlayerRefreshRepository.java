package xyz.mcutils.backend.repository.postgres;

import org.jetbrains.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.common.TextureIds;
import xyz.mcutils.backend.repository.postgres.RefreshSweepRepository.SweepBatch;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Picks the players one refresh run checks and loads what the check needs. A run takes the due hot
 * players first, then fills the rest of its chunk with cold players from the sweep cursor.
 */
@Repository
public class PlayerRefreshRepository {
    private static final String LOAD_DUE = """
            SELECT p.pid, p.uuid, p.username, p.legacy_account,
                   sk.texture_id AS skin_texture_id, c.texture_id AS cape_texture_id,
                   h.pid IS NOT NULL AS hot,
                   COALESCE(h.change_count, 0) AS change_count,
                   COALESCE(h.observed_days, 0) AS observed_days,
                   COALESCE(h.last_updated, GREATEST(:last_passed::timestamptz, p.first_seen)) AS last_updated
            FROM players p
            JOIN skins sk ON sk.id = p.skin_id
            LEFT JOIN capes c ON c.id = p.cape_id
            LEFT JOIN refresh_hot h ON h.pid = p.pid
            WHERE p.pid = ANY(:pids::bigint[])
            ORDER BY p.pid
            """;

    private final JdbcClient jdbc;
    private final RefreshHotRepository refreshHotRepository;
    private final RefreshSweepRepository refreshSweepRepository;

    public PlayerRefreshRepository(JdbcClient jdbc, RefreshHotRepository refreshHotRepository, RefreshSweepRepository refreshSweepRepository) {
        this.jdbc = jdbc;
        this.refreshHotRepository = refreshHotRepository;
        this.refreshSweepRepository = refreshSweepRepository;
    }

    /**
     * A claimed player: everything the refresh needs to detect changes, read in one query.
     * <p>
     * A cold player ({@code hot} false) has no evidence of its own: {@code changeCount} and
     * {@code observedDays} are 0 and {@code lastUpdated} is when the sweep last checked it, so the schedule
     * math yields the observation window a change found now is counted over.
     */
    public record DuePlayer(
            long pid,
            UUID uuid,
            String username,
            boolean legacyAccount,
            String skinTextureId,
            @Nullable String capeTextureId,
            boolean hot,
            double changeCount,
            double observedDays,
            Instant lastUpdated
    ) {}

    /**
     * Claims up to {@code limit} players for one run. The sweep cursor advances as part of the claim, so
     * callers must either refresh every returned player or accept that a failed cold check waits for the
     * next pass.
     */
    @Transactional
    public List<DuePlayer> claimDue(Instant now, int limit) {
        List<Long> hotPids = this.refreshHotRepository.selectDue(now, limit);
        SweepBatch sweep = this.refreshSweepRepository.claim(now, limit - hotPids.size());
        Set<Long> pids = new LinkedHashSet<>(hotPids);
        pids.addAll(sweep.pids());
        if (pids.isEmpty()) {
            return List.of();
        }
        OffsetDateTime lastPassed = sweep.lastPassed() != null ? OffsetDateTime.ofInstant(sweep.lastPassed(), ZoneOffset.UTC) : null;
        return this.jdbc.sql(LOAD_DUE)
                .param("pids", pids.stream().mapToLong(Long::longValue).toArray())
                .param("last_passed", lastPassed, Types.TIMESTAMP_WITH_TIMEZONE)
                .query((resultSet, row) -> new DuePlayer(
                        resultSet.getLong("pid"),
                        resultSet.getObject("uuid", UUID.class),
                        resultSet.getString("username"),
                        resultSet.getBoolean("legacy_account"),
                        TextureIds.fromBytes(resultSet.getBytes("skin_texture_id")),
                        TextureIds.fromBytes(resultSet.getBytes("cape_texture_id")),
                        resultSet.getBoolean("hot"),
                        resultSet.getDouble("change_count"),
                        resultSet.getDouble("observed_days"),
                        resultSet.getObject("last_updated", OffsetDateTime.class).toInstant()))
                .list();
    }

    public record PlayerStats(Instant lastUpdated, long monthlyViews) {}

    /**
     * Both profile counters. A hot player reports its own last refresh; a cold one reports when the sweep
     * last checked it, or its first sighting before any checkpoint covers it. Empty when the player does not exist.
     */
    @Transactional(readOnly = true)
    public Optional<PlayerStats> loadStats(long pid) {
        record Row(Instant firstSeen, @Nullable Instant hotLastUpdated, long views) {}
        Optional<Row> row = this.jdbc.sql("""
                        SELECT p.first_seen, h.last_updated, COALESCE(v.views, 0) AS views
                        FROM players p
                        LEFT JOIN refresh_hot h ON h.pid = p.pid
                        LEFT JOIN player_monthly_views v ON v.pid = p.pid
                        WHERE p.pid = :pid
                        """)
                .param("pid", pid)
                .query((resultSet, rowNumber) -> {
                    OffsetDateTime hotLastUpdated = resultSet.getObject("last_updated", OffsetDateTime.class);
                    return new Row(
                            resultSet.getObject("first_seen", OffsetDateTime.class).toInstant(),
                            hotLastUpdated != null ? hotLastUpdated.toInstant() : null,
                            resultSet.getLong("views"));
                })
                .optional();
        return row.map(found -> {
            Instant lastUpdated = found.hotLastUpdated() != null
                    ? found.hotLastUpdated()
                    : this.refreshSweepRepository.lastPassed(pid).orElse(found.firstSeen());
            return new PlayerStats(lastUpdated, found.views());
        });
    }
}

package xyz.mcutils.backend.repository.postgres;

import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.common.TextureIds;
import xyz.mcutils.backend.repository.postgres.RefreshSweepRepository.SweepBatch;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Picks the players one refresh run checks and loads what the check needs. A run takes the due hot
 * players first, then fills the rest of its chunk with cold players from the sweep cursor.
 */
@Repository
public class PlayerRefreshRepository {
    private static final String LOAD_DUE = """
            SELECT p.pid, p.uuid, p.username, p.legacy_account, p.skin_id,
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
    private final double sweepShare;
    private final double hotShare;

    public PlayerRefreshRepository(
            JdbcClient jdbc,
            RefreshHotRepository refreshHotRepository,
            RefreshSweepRepository refreshSweepRepository,
            @Value("${mc-utils.player-refresh.sweep-share:0.1}") double sweepShare,
            @Value("${mc-utils.player-refresh.hot-share:0.4}") double hotShare
    ) {
        this.jdbc = jdbc;
        this.refreshHotRepository = refreshHotRepository;
        this.refreshSweepRepository = refreshSweepRepository;
        this.sweepShare = sweepShare;
        this.hotShare = hotShare;
    }

    /**
     * The part of a {@code limit}-player chunk the sweep is guaranteed, rounded up so a nonzero share
     * always reserves at least one player.
     */
    static int sweepReserve(int limit, double sweepShare) {
        return Math.clamp((long) Math.ceil(limit * sweepShare), 0, limit);
    }

    /**
     * The part of a {@code limit}-player chunk hot players are guaranteed, rounded up like
     * {@link #sweepReserve}. Capped at {@code limit}; callers further cap it at the hot share left after the sweep.
     */
    static int hotFloor(int limit, double hotShare) {
        return Math.clamp((long) Math.ceil(limit * hotShare), 0, limit);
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
            long skinId,
            String skinTextureId,
            @Nullable String capeTextureId,
            boolean hot,
            double changeCount,
            double observedDays,
            Instant lastUpdated
    ) {}

    /**
     * Claims up to {@code limit} players for one run, hot players first, and the cold sweep takes the rest.
     * <p>
     * Hot players may take at most {@code limit} minus the sweep reserve, so a hot backlog cannot starve the
     * sweep. They are guaranteed a minimum share of the chunk: due players first, then early ones (see
     * {@link RefreshHotRepository#claimEarly}) when too few are due. The sweep claims whatever hot leaves. If
     * the sweep comes up short and the due hot claim filled its cap, the leftover slots go to more due hot
     * players. Hot players are leased and the sweep cursor advances as part of the claim, so callers must
     * either refresh every returned player or accept that a failed cold check waits for the next pass.
     */
    @Transactional
    public List<DuePlayer> claimDue(Instant now, int limit) {
        int hotCap = limit - sweepReserve(limit, this.sweepShare);
        int hotFloor = Math.min(hotFloor(limit, this.hotShare), hotCap);
        List<Long> dueHotPids = this.refreshHotRepository.claimDue(now, hotCap);
        List<Long> hotPids = new ArrayList<>(dueHotPids);
        if (hotPids.size() < hotFloor) {
            hotPids.addAll(this.refreshHotRepository.claimEarly(now, hotFloor - hotPids.size()));
        }
        SweepBatch sweep = this.refreshSweepRepository.claim(now, limit - hotPids.size());
        int unused = limit - hotPids.size() - sweep.pids().size();
        if (dueHotPids.size() == hotCap && unused > 0) {
            hotPids.addAll(this.refreshHotRepository.claimDue(now, unused));
        }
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
                        resultSet.getLong("skin_id"),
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
     * Both profile counters of every player in {@code pids}, in one query. A hot player reports its own last
     * refresh; a cold one reports when the sweep last checked it, or its first sighting before any checkpoint
     * covers it. A player that does not exist is absent from the result.
     */
    @Transactional(readOnly = true)
    public Map<Long, PlayerStats> loadStats(Collection<Long> pids) {
        if (pids.isEmpty()) {
            return Map.of();
        }
        record Row(long pid, PlayerStats stats) {}
        return this.jdbc.sql("""
                        SELECT p.pid, p.first_seen, h.last_updated, COALESCE(v.views, 0) AS views,
                               %s AS last_passed
                        FROM players p
                        LEFT JOIN refresh_hot h ON h.pid = p.pid
                        LEFT JOIN player_monthly_views v ON v.pid = p.pid
                        WHERE p.pid = ANY(:pids::bigint[])
                        """.formatted(RefreshSweepRepository.lastPassedSql("p.pid")))
                .param("pids", pids.stream().mapToLong(Long::longValue).toArray())
                .query((resultSet, rowNumber) -> {
                    OffsetDateTime hotLastUpdated = resultSet.getObject("last_updated", OffsetDateTime.class);
                    OffsetDateTime lastPassed = resultSet.getObject("last_passed", OffsetDateTime.class);
                    OffsetDateTime lastUpdated = hotLastUpdated != null ? hotLastUpdated
                            : lastPassed != null ? lastPassed
                            : resultSet.getObject("first_seen", OffsetDateTime.class);
                    return new Row(resultSet.getLong("pid"), new PlayerStats(lastUpdated.toInstant(), resultSet.getLong("views")));
                })
                .list().stream()
                .collect(Collectors.toMap(Row::pid, Row::stats));
    }
}

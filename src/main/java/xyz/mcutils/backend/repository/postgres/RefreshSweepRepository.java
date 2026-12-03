package xyz.mcutils.backend.repository.postgres;

import org.jetbrains.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * The cursor that sweeps every cold player in {@code pid} order, and the checkpoints that record when it
 * got where. Cold players have no schedule of their own, so the checkpoints are the only record of when
 * the sweep last checked one.
 */
@Repository
public class RefreshSweepRepository {
    static final Duration CHECKPOINT_INTERVAL = Duration.ofMinutes(1);

    private final JdbcClient jdbc;

    public RefreshSweepRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record SweepCursor(long cursorPid, int pass) {}

    /**
     * Cold players claimed by one sweep step. {@code lastPassed} is when the previous pass finished, which
     * is when the sweep last checked all of them, or null during the first pass.
     */
    public record SweepBatch(List<Long> pids, @Nullable Instant lastPassed) {}

    public SweepCursor cursor() {
        return this.jdbc.sql("SELECT cursor_pid, pass FROM refresh_sweep WHERE id = 1")
                .query((resultSet, row) -> new SweepCursor(resultSet.getLong("cursor_pid"), resultSet.getInt("pass")))
                .single();
    }

    /**
     * Claims the next {@code limit} cold players after the cursor and moves the cursor onto the last one.
     * Hot players are skipped, as they are scheduled on their own. A step that finds fewer players than
     * asked has reached the end of {@code players}: the cursor returns to 0 and the pass increments.
     * <p>
     * Writes a checkpoint when none has been written in the last {@link #CHECKPOINT_INTERVAL}, and drops the
     * checkpoints of passes older than the previous one. A wrapping step checkpoints the pass it finishes.
     */
    @Transactional
    public SweepBatch claim(Instant now, int limit) {
        if (limit <= 0) {
            return new SweepBatch(List.of(), null);
        }
        SweepCursor cursor = this.jdbc.sql("SELECT cursor_pid, pass FROM refresh_sweep WHERE id = 1 FOR UPDATE")
                .query((resultSet, row) -> new SweepCursor(resultSet.getLong("cursor_pid"), resultSet.getInt("pass")))
                .single();
        List<Long> pids = this.jdbc.sql("""
                        SELECT p.pid FROM players p
                        WHERE p.pid > :cursor
                          AND NOT EXISTS (SELECT 1 FROM refresh_hot h WHERE h.pid = p.pid)
                        ORDER BY p.pid
                        LIMIT :limit
                        """)
                .param("cursor", cursor.cursorPid())
                .param("limit", limit)
                .query(Long.class)
                .list();
        Instant lastPassed = previousPassEnd(cursor.pass());

        boolean wrapped = pids.size() < limit && (cursor.cursorPid() > 0 || !pids.isEmpty());
        long swept = pids.isEmpty() ? cursor.cursorPid() : pids.getLast();
        if (wrapped) {
            swept = Math.max(swept, this.jdbc.sql("SELECT COALESCE(max(pid), 0) FROM players").query(Long.class).single());
        }
        boolean checkpointed = writeCheckpoint(now, cursor.pass(), swept);
        long nextCursor = wrapped ? 0 : swept;
        int nextPass = wrapped ? cursor.pass() + 1 : cursor.pass();
        if (nextCursor != cursor.cursorPid() || nextPass != cursor.pass()) {
            this.jdbc.sql("UPDATE refresh_sweep SET cursor_pid = :cursor, pass = :pass WHERE id = 1")
                    .param("cursor", nextCursor)
                    .param("pass", nextPass)
                    .update();
        }
        if (checkpointed || wrapped) {
            this.jdbc.sql("DELETE FROM refresh_sweep_checkpoints WHERE pass < :pass")
                    .param("pass", nextPass - 1)
                    .update();
        }
        return new SweepBatch(pids, lastPassed);
    }

    /**
     * When the sweep last checked the player: the oldest checkpoint of the current pass the cursor had
     * reached the player by, else the last checkpoint of the previous pass. Empty before any checkpoint covers
     * the player.
     */
    @Transactional(readOnly = true)
    public Optional<Instant> lastPassed(long pid) {
        OffsetDateTime passed = this.jdbc.sql("""
                        SELECT COALESCE(
                            (SELECT min(c.at) FROM refresh_sweep_checkpoints c WHERE c.pass = s.pass AND c.cursor_pid >= :pid),
                            (SELECT max(c.at) FROM refresh_sweep_checkpoints c WHERE c.pass = s.pass - 1))
                        FROM refresh_sweep s WHERE s.id = 1
                        """)
                .param("pid", pid)
                .query((resultSet, row) -> resultSet.getObject(1, OffsetDateTime.class))
                .list()
                .getFirst();
        return Optional.ofNullable(passed).map(OffsetDateTime::toInstant);
    }

    private @Nullable Instant previousPassEnd(int pass) {
        OffsetDateTime end = this.jdbc.sql("SELECT max(at) FROM refresh_sweep_checkpoints WHERE pass = :pass")
                .param("pass", pass - 1)
                .query((resultSet, row) -> resultSet.getObject(1, OffsetDateTime.class))
                .list()
                .getFirst();
        return end != null ? end.toInstant() : null;
    }

    private boolean writeCheckpoint(Instant now, int pass, long cursorPid) {
        return this.jdbc.sql("""
                        INSERT INTO refresh_sweep_checkpoints (at, pass, cursor_pid)
                        SELECT :at, :pass, :cursor
                        WHERE NOT EXISTS (SELECT 1 FROM refresh_sweep_checkpoints WHERE at > :since)
                        ON CONFLICT (at) DO NOTHING
                        """)
                .param("at", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .param("since", OffsetDateTime.ofInstant(now.minus(CHECKPOINT_INTERVAL), ZoneOffset.UTC))
                .param("pass", pass)
                .param("cursor", cursorPid)
                .update() > 0;
    }
}

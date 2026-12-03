package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * How many UUIDs each player has submitted. Only players who have submitted have a row.
 */
@Repository
public class PlayerSubmissionRepository {
    private final JdbcClient jdbc;

    public PlayerSubmissionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds {@code count} to the player's total, creating the row on the first submission.
     */
    public void increment(long pid, long count) {
        this.jdbc.sql("""
                        INSERT INTO player_submissions (pid, uuids) VALUES (:pid, :count)
                        ON CONFLICT (pid) DO UPDATE SET uuids = player_submissions.uuids + EXCLUDED.uuids
                        """)
                .param("pid", pid)
                .param("count", count)
                .update();
    }

    public long countFor(long pid) {
        return this.jdbc.sql("SELECT uuids FROM player_submissions WHERE pid = :pid")
                .param("pid", pid)
                .query(Long.class)
                .optional()
                .orElse(0L);
    }
}

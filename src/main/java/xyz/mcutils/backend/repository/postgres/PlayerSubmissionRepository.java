package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.model.persistence.postgres.PlayerSubmissionRow;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * How many UUIDs each player has submitted. Only players who have submitted have a row.
 */
@Repository
public class PlayerSubmissionRepository {
    private final JdbcClient jdbc;
    private final PlayerSubmissionRowRepository rowRepository;

    public PlayerSubmissionRepository(JdbcClient jdbc, PlayerSubmissionRowRepository rowRepository) {
        this.jdbc = jdbc;
        this.rowRepository = rowRepository;
    }

    /**
     * Adds each count to its player's total in one statement, creating the rows of first submissions.
     */
    public void incrementAll(Map<Long, Long> countsByPid) {
        if (countsByPid.isEmpty()) {
            return;
        }
        long[] pids = countsByPid.keySet().stream().sorted().mapToLong(Long::longValue).toArray();
        long[] counts = new long[pids.length];
        for (int i = 0; i < pids.length; i++) {
            counts[i] = countsByPid.get(pids[i]);
        }
        this.jdbc.sql("""
                        INSERT INTO player_submissions (pid, uuids)
                        SELECT unnest(:pids::bigint[]), unnest(:counts::bigint[])
                        ON CONFLICT (pid) DO UPDATE SET uuids = player_submissions.uuids + EXCLUDED.uuids
                        """)
                .param("pids", pids)
                .param("counts", counts)
                .update();
    }

    /**
     * How many UUIDs each player in {@code pids} has submitted, in one query. A player who never has is absent
     * from the result.
     */
    public Map<Long, Long> countFor(Collection<Long> pids) {
        Map<Long, Long> countsByPid = new HashMap<>();
        for (PlayerSubmissionRow row : this.rowRepository.findAllById(pids)) {
            countsByPid.put(row.getPid(), row.getUuids());
        }
        return countsByPid;
    }
}

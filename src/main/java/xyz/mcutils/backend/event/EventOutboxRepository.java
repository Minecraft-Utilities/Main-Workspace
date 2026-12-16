package xyz.mcutils.backend.event;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalLong;

/**
 * The Postgres side of the event store: writers append events in their own transaction, and the
 * single relay claims, reads and deletes them in batches.
 */
@Repository
public class EventOutboxRepository {
    static final int DEPTH_CAP = 1_000_000;

    private final JdbcTemplate jdbc;
	private final TransactionTemplate batchTransaction;
    private final JsonMapper jsonMapper;

    public EventOutboxRepository(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
		this.batchTransaction = new TransactionTemplate(transactionManager);
		this.batchTransaction.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        this.jsonMapper = jsonMapper;
    }

    /**
     * Inserts the events as one batch. Must run inside the transaction that changes the state they
     * describe, so both commit or neither does.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(List<OutboxEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        this.jdbc.batchUpdate(
                "INSERT INTO event_outbox (pid, kind, payload, at) VALUES (?, ?, ?::jsonb, ?)",
                events,
                events.size(),
                (statement, event) -> {
                    statement.setLong(1, event.pid());
                    statement.setShort(2, event.payload().kind().code());
                    statement.setString(3, encode(event.payload()));
                    statement.setObject(4, OffsetDateTime.ofInstant(event.at(), ZoneOffset.UTC));
                });
    }

    /**
     * Fixes the contents of the next batch. If a batch is already claimed, a previous run died
     * mid-batch, so the lowest one is returned unchanged and a retry sends exactly the same rows.
     * Rows from transactions that haven't committed are invisible here and land in a later batch.
     *
     * @return the batch number, or empty when there is nothing to relay
     */
    public OptionalLong claimBatch(int size) {
		Long batch = this.batchTransaction.execute((status) -> {
            OptionalLong claimed = claimedBatch();
            if (claimed.isPresent()) {
                return claimed.getAsLong();
            }
            Long next = this.jdbc.queryForObject("SELECT nextval('event_relay_batch_seq')", Long.class);
            int updated = this.jdbc.update("""
                    UPDATE event_outbox SET batch = ?
                    WHERE id IN (SELECT id FROM event_outbox WHERE batch IS NULL ORDER BY id LIMIT ?)
                    """, next, size);
            return updated > 0 ? next : null;
        });
        return batch == null ? OptionalLong.empty() : OptionalLong.of(batch);
    }

    /**
     * The lowest batch whose rows are still in the outbox: one a relay claimed but did not finish.
     */
    public OptionalLong claimedBatch() {
        Long batch = this.jdbc.queryForObject("SELECT min(batch) FROM event_outbox WHERE batch IS NOT NULL", Long.class);
        return batch == null ? OptionalLong.empty() : OptionalLong.of(batch);
    }

    /**
     * A cheap check on the pooled connections, so an idle relay never opens its lock connection. The
     * count stops at {@code minBatchSize}, so the check stays cheap however deep the outbox is.
     *
     * @return true if the outbox holds at least {@code minBatchSize} rows, or its oldest row is at
     * least {@code maxAgeSeconds} old
     */
    public boolean isDrainDue(int minBatchSize, long maxAgeSeconds) {
        return Boolean.TRUE.equals(this.jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM (SELECT 1 FROM event_outbox LIMIT ?) capped) >= ?
                    OR coalesce((SELECT EXTRACT(EPOCH FROM now() - at) FROM event_outbox ORDER BY id LIMIT 1), 0) >= ?
                """, Boolean.class, minBatchSize, minBatchSize, maxAgeSeconds));
    }

    /**
     * Moves the batch and outbox id sequences past what ClickHouse already holds, for the case that
     * Postgres came back from a restore or a reset and would otherwise hand out numbers ClickHouse has
     * seen: a reused batch number is deduplicated away and a reused event id is a duplicate event.
     *
     * <p>Rows that were appended before the id sequence was moved already carry ids ClickHouse has
     * seen, and an identity column cannot be updated, so the unclaimed ones are re-inserted in order
     * to take new ids.
     *
     * @return how many of the two sequences had to be moved
     */
    public int advanceSequencesPast(long maxEventId, long maxBatch) {
        int advanced = this.jdbc.queryForList("""
                SELECT setval('event_relay_batch_seq', ?) WHERE ? > coalesce(pg_sequence_last_value('event_relay_batch_seq'::regclass), 0)
                """, maxBatch, maxBatch).size();
        int idSequenceAdvanced = this.jdbc.queryForList("""
                SELECT setval(sequence, ?) FROM (SELECT pg_get_serial_sequence('event_outbox', 'id')::regclass AS sequence) outbox
                WHERE ? > coalesce(pg_sequence_last_value(sequence), 0)
                """, maxEventId, maxEventId).size();
        if (idSequenceAdvanced > 0) {
            this.jdbc.update("""
                    WITH stale AS (DELETE FROM event_outbox WHERE batch IS NULL AND id <= ? RETURNING id, pid, kind, payload, at)
                    INSERT INTO event_outbox (pid, kind, payload, at) SELECT pid, kind, payload, at FROM stale ORDER BY id
                    """, maxEventId);
        }
        return advanced + idSequenceAdvanced;
    }

    /**
     * @param depth             the number of rows, saturating at {@value #DEPTH_CAP}
     * @param oldestAgeSeconds  the age of the lowest-id row, 0 when the outbox is empty
     */
    public record OutboxStats(long depth, double oldestAgeSeconds) {}

    /**
     * Bounded, so a runaway outbox cannot make the metrics query itself the next problem.
     */
    public OutboxStats stats() {
        return this.jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM (SELECT 1 FROM event_outbox LIMIT ?) capped) AS depth,
                       coalesce((SELECT EXTRACT(EPOCH FROM now() - at) FROM event_outbox ORDER BY id LIMIT 1), 0) AS oldest_age_seconds
                """, (resultSet, rowNumber) -> new OutboxStats(resultSet.getLong("depth"), resultSet.getDouble("oldest_age_seconds")), DEPTH_CAP);
    }

    public List<StoredEvent> readBatch(long batch) {
        return this.jdbc.query("""
                SELECT id, pid, kind, payload::text AS payload, at
                FROM event_outbox WHERE batch = ? ORDER BY id
                """, (resultSet, rowNumber) -> {
            EventKind kind = EventKind.fromCode(resultSet.getShort("kind"));
            return new StoredEvent(
                    resultSet.getLong("id"),
                    resultSet.getLong("pid"),
                    decode(kind, resultSet.getString("payload")),
                    resultSet.getObject("at", OffsetDateTime.class).toInstant());
        }, batch);
    }

	/**
	 * Claims must survive a failed delivery. Only the projection writes and the final
	 * acknowledgement share this second transaction.
	 */
	void commitBatch(Runnable completion) {
		batchTransaction.executeWithoutResult(status -> completion.run());
	}

	void deleteBatch(long batch) {
		if (jdbc.update("DELETE FROM event_outbox WHERE batch = ?", batch) == 0) {
			throw new IllegalStateException("Missing outbox claim for batch " + batch);
		}
	}

    private String encode(EventPayload payload) {
        try {
            return this.jsonMapper.writeValueAsString(payload);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot serialize " + payload, exception);
        }
    }

    private EventPayload decode(EventKind kind, String json) {
        try {
            return this.jsonMapper.readValue(json, kind.payloadType());
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot read " + kind + " payload " + json, exception);
        }
    }
}

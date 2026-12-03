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
    private final JdbcTemplate jdbc;
    private final TransactionTemplate claimTransaction;
    private final JsonMapper jsonMapper;

    public EventOutboxRepository(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.claimTransaction = new TransactionTemplate(transactionManager);
        this.claimTransaction.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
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
        Long batch = this.claimTransaction.execute(status -> {
            Long claimed = this.jdbc.queryForObject("SELECT min(batch) FROM event_outbox WHERE batch IS NOT NULL", Long.class);
            if (claimed != null) {
                return claimed;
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

    public List<StoredEvent> readBatch(long batch) {
        return this.jdbc.query("""
                SELECT id, pid, kind, payload::text AS payload, at
                FROM event_outbox WHERE batch = ? ORDER BY id
                """, (rows, rowNumber) -> {
            EventKind kind = EventKind.fromCode(rows.getShort("kind"));
            return new StoredEvent(
                    rows.getLong("id"),
                    rows.getLong("pid"),
                    decode(kind, rows.getString("payload")),
                    rows.getObject("at", OffsetDateTime.class).toInstant());
        }, batch);
    }

    public void deleteBatch(long batch) {
        this.jdbc.update("DELETE FROM event_outbox WHERE batch = ?", batch);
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

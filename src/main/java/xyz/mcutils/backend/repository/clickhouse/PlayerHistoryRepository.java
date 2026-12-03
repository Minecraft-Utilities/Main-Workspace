package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.event.EventKind;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A player's skin, cape and name history, read from {@code events} as a key range on
 * {@code (pid, kind)}. Every history is returned newest first, each entry with the value it replaced.
 */
@Repository
public class PlayerHistoryRepository {
    // The window spans the whole partition so lagInFrame can see the row before the current one.
    private static final String HISTORY_SQL = """
            SELECT value, previous, at FROM (
                SELECT
                    value.%1$s AS value,
                    lagInFrame(value.%1$s, 1, NULL) OVER (ORDER BY at, id ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS previous,
                    toUnixTimestamp64Milli(at) AS at,
                    id
                FROM events
                WHERE pid = {pid:UInt64} AND kind = {kind:String}
            )
            ORDER BY at DESC, id DESC
            """;

    private final Client client;

    public PlayerHistoryRepository(Client client) {
        this.client = client;
    }

    /**
     * A change of one value of a player: the new value, the one it replaced and when. {@code previous} is
     * null for the first event of the history and when the previous cape was removed.
     *
     * @param value the new value; for a cape, null means the cape was removed
     */
    public record Change<T>(T value, T previous, Instant at) {}

    public List<Change<Long>> skinHistory(long pid) {
        return history(pid, EventKind.SKIN, "Int64", (row) -> row.getLong("value"), (row) -> row.getLong("previous"));
    }

    public List<Change<Long>> capeHistory(long pid) {
        return history(pid, EventKind.CAPE, "Int64", (row) -> row.getLong("value"), (row) -> row.getLong("previous"));
    }

    public List<Change<String>> nameHistory(long pid) {
        return history(pid, EventKind.NAME, "String", (row) -> row.getString("value"), (row) -> row.getString("previous"));
    }

    private <T> List<Change<T>> history(
            long pid,
            EventKind kind,
            String variantType,
            Function<GenericRecord, T> valueReader,
            Function<GenericRecord, T> previousReader
    ) {
        return this.client.queryAll(HISTORY_SQL.formatted(variantType), Map.of("pid", pid, "kind", kind.name().toLowerCase()))
                .stream()
                .map((row) -> new Change<>(
                        row.hasValue("value") ? valueReader.apply(row) : null,
                        row.hasValue("previous") ? previousReader.apply(row) : null,
                        Instant.ofEpochMilli(row.getLong("at"))))
                .toList();
    }
}

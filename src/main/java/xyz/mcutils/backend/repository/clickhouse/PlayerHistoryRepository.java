package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.event.EventKind;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The skin, cape and name history of many players, read from {@code events} as a key range on
 * {@code (pid, kind)}. Each history is returned newest first, every entry with the value it replaced.
 * Each read is one query however many players it covers.
 */
@Repository
public class PlayerHistoryRepository {
    // The aliases differ from the column names because ClickHouse resolves a name to the alias first, which
    // would feed the already extracted value back into variantElement. The frame spans the whole partition
    // so lagInFrame can see the row before the current one.
    private static final String HISTORY_SQL = """
            SELECT pid, changedValue, replacedValue, atMillis FROM (
                SELECT
                    pid,
                    variantElement(value, {variantType:String}) AS changedValue,
                    lagInFrame(variantElement(value, {variantType:String}), 1, NULL)
                        OVER (PARTITION BY pid ORDER BY at, id ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS replacedValue,
                    toUnixTimestamp64Milli(at) AS atMillis,
                    at,
                    id
                FROM events
                WHERE pid IN {pids:Array(UInt64)} AND kind = {kind:String}
            )
            ORDER BY pid, at DESC, id DESC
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

    /**
     * Skin ids of every player in {@code pids}. A player without events is absent from the result.
     */
    public Map<Long, List<Change<Long>>> skinHistories(Collection<Long> pids) {
        return histories(pids, EventKind.SKIN, "Int64", GenericRecord::getLong);
    }

    /**
     * Cape ids of every player in {@code pids}. A player without events is absent from the result.
     */
    public Map<Long, List<Change<Long>>> capeHistories(Collection<Long> pids) {
        return histories(pids, EventKind.CAPE, "Int64", GenericRecord::getLong);
    }

    /**
     * Names of every player in {@code pids}. A player without events is absent from the result.
     */
    public Map<Long, List<Change<String>>> nameHistories(Collection<Long> pids) {
        return histories(pids, EventKind.NAME, "String", GenericRecord::getString);
    }

    private <T> Map<Long, List<Change<T>>> histories(
            Collection<Long> pids,
            EventKind kind,
            String variantType,
            ColumnReader<T> reader
    ) {
        if (pids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Change<T>>> historiesByPid = new HashMap<>();
        for (GenericRecord row : this.client.queryAll(
                HISTORY_SQL,
                Map.of("pids", List.copyOf(pids), "kind", kind.sqlName(), "variantType", variantType))) {
            historiesByPid.computeIfAbsent(row.getLong("pid"), (_) -> new ArrayList<>()).add(new Change<>(
                    row.hasValue("changedValue") ? reader.read(row, "changedValue") : null,
                    row.hasValue("replacedValue") ? reader.read(row, "replacedValue") : null,
                    Instant.ofEpochMilli(row.getLong("atMillis"))));
        }
        return historiesByPid;
    }

    private interface ColumnReader<T> {
        T read(GenericRecord row, String column);
    }
}

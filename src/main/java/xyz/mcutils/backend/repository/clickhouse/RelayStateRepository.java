package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the relay reads back from ClickHouse: the owner state stored by earlier batches, and the
 * highest event id and batch it holds. Every owner read takes the number of the batch being
 * relayed and sees only batches before it, so a retry of a half-written batch reads exactly what the
 * first attempt did.
 */
@Repository
public class RelayStateRepository {
    private static final String METRIC_NAME = "relay-state";

    // ClickHouse refuses an HTTP query parameter over 128 KiB ("Field value too long"). 5,000 values
    // are at most 5,000 * 22 characters as a UInt64 array, so each chunk stays under that limit.
    private static final int PARAMETER_CHUNK = 5_000;

    private final Client client;

    public RelayStateRepository(Client client) {
        this.client = client;
    }

    /**
     * @param id  the skin or cape
     * @param pid the player
     */
    public record OwnerPair(long id, long pid) {}

    /**
     * @param maxEventId the highest event id stored, or 0 if there is none
     * @param maxBatch   the highest batch number stored, or 0 if there is none
     */
    public record StoredPosition(long maxEventId, long maxBatch) {}

    /**
     * The pairs among {@code pairs} that were stored by a batch before {@code batch}. Served by the
     * owners table's {@code by_pair} projection, so it reads the pairs' granules and not the owners of
     * the cosmetics.
     */
    public Set<OwnerPair> existingPairs(CosmeticFamily family, long batch, Collection<OwnerPair> pairs) {
        Set<OwnerPair> existing = new HashSet<>();
        for (List<OwnerPair> chunk : chunks(pairs)) {
            List<Long> ids = chunk.stream().map(OwnerPair::id).toList();
            List<Long> pids = chunk.stream().map(OwnerPair::pid).toList();
            ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                    "SELECT id, pid FROM " + family.ownersTable()
                            + " WHERE batch < {batch:UInt64} AND (id, pid) IN arrayZip({ids:Array(UInt64)}, {pids:Array(UInt64)})",
                    Map.of("batch", batch, "ids", ids, "pids", pids)))
                    .forEach((row) -> existing.add(new OwnerPair(row.getLong("id"), row.getLong("pid"))));
        }
        return existing;
    }

    /**
     * The highest ordinal each of {@code ids} had after a batch before {@code batch}. An id with no
     * owners yet is absent. It reads one row per batch that added owners to the id, never the owners.
     */
    public Map<Long, Long> highestOrdinals(CosmeticFamily family, long batch, Collection<Long> ids) {
        Map<Long, Long> highest = new HashMap<>();
        for (List<Long> chunk : chunks(ids)) {
            ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                    "SELECT id, max(ordinal) AS ordinal FROM " + family.headsTable()
                            + " WHERE batch < {batch:UInt64} AND id IN {ids:Array(UInt64)} GROUP BY id",
                    Map.of("batch", batch, "ids", chunk)))
                    .forEach((row) -> highest.put(row.getLong("id"), row.getLong("ordinal")));
        }
        return highest;
    }

    private static <T> List<List<T>> chunks(Collection<T> values) {
        List<T> all = List.copyOf(values);
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < all.size(); from += PARAMETER_CHUNK) {
            chunks.add(all.subList(from, Math.min(all.size(), from + PARAMETER_CHUNK)));
        }
        return chunks;
    }

    /**
     * Scans the whole events table once, so call it once per process.
     */
    public StoredPosition storedPosition() {
        GenericRecord row = ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT max(id) AS max_event_id, max(batch) AS max_batch FROM events")).getFirst();
        return new StoredPosition(row.getLong("max_event_id"), row.getLong("max_batch"));
    }
}

package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Owner counts, the first owner and owner pages of one skin or cape. Pages are an {@code ordinal}
 * range over the owners table, so page 1 and page 100,000 cost the same.
 */
@Repository
public class OwnerRepository {
    private static final String METRIC_NAME = "owner";

    private final Client client;

    public OwnerRepository(Client client) {
        this.client = client;
    }

    public enum Order {
        NEWEST_FIRST,
        OLDEST_FIRST
    }

    /**
     * @param uniqueOwners  players that ever had the cosmetic
     * @param currentOwners players wearing it now
     */
    public record Counts(long uniqueOwners, long currentOwners) {}

    public record FirstOwner(long pid, Instant at) {}

    /**
     * @param ordinal the owner's 1-based position in discovery order
     */
    public record Owner(long pid, Instant at, long ordinal) {}

    /**
     * Sums the unmerged delta rows of the id, so the counts are exact before a background merge. An id
     * nobody owns has zero counts.
     */
    public Counts counts(CosmeticFamily family, long id) {
        GenericRecord row = ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT sum(unique_owners) AS unique_owners, sum(current_owners) AS current_owners FROM "
                        + family.totalsTable() + " WHERE id = {id:UInt64}",
                Map.of("id", id)).getFirst());
        return new Counts(row.getLong("unique_owners"), row.getLong("current_owners"));
    }

    /**
     * Unique owner counts of many ids in one query. An id nobody owns is absent from the result.
     */
    public Map<Long, Long> uniqueOwners(CosmeticFamily family, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> uniqueOwners = new HashMap<>();
        ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT id, sum(unique_owners) AS unique_owners FROM " + family.totalsTable()
                        + " WHERE id IN {ids:Array(UInt64)} GROUP BY id",
                Map.of("ids", List.copyOf(ids))))
                .forEach((row) -> uniqueOwners.put(row.getLong("id"), row.getLong("unique_owners")));
        return uniqueOwners;
    }

    public Optional<FirstOwner> firstOwner(CosmeticFamily family, long id) {
        return ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                        "SELECT pid, toUnixTimestamp64Milli(at) AS at FROM " + family.firstsTable() + " WHERE id = {id:UInt64} LIMIT 1",
                        Map.of("id", id))).stream()
                .findFirst()
                .map((row) -> new FirstOwner(row.getLong("pid"), Instant.ofEpochMilli(row.getLong("at"))));
    }

    /**
     * Reads {@code limit} owners starting {@code offset} owners from the chosen end. Newest first
     * counts down from the highest ordinal, oldest first up from 1. Past the last owner the page is
     * short or empty.
     */
    public List<Owner> page(CosmeticFamily family, long id, Order order, long offset, int limit) {
        long lowest;
        long highest;
        if (order == Order.OLDEST_FIRST) {
            lowest = offset + 1;
            highest = offset + limit;
        } else {
            long newest = ownerCount(family, id);
            highest = newest - offset;
            lowest = Math.max(1, highest - limit + 1);
        }
        if (highest < lowest) {
            return List.of();
        }
        String direction = order == Order.OLDEST_FIRST ? "ASC" : "DESC";
        return ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                        "SELECT pid, toUnixTimestamp64Milli(at) AS at, ordinal FROM " + family.ownersTable()
                                + " WHERE id = {id:UInt64} AND ordinal BETWEEN {lowest:UInt64} AND {highest:UInt64} ORDER BY ordinal " + direction,
                        Map.of("id", id, "lowest", lowest, "highest", highest))).stream()
                .map((row) -> new Owner(row.getLong("pid"), Instant.ofEpochMilli(row.getLong("at")), row.getLong("ordinal")))
                .toList();
    }

    /**
     * How many owners the id has in the owners table, which is the ordinal of the newest owner. Paging
     * against this number rather than the totals table keeps a page from reaching past the total while
     * the totals are written after the owners. Reads the id's last row in key order, which stops after
     * one granule, where {@code max(ordinal)} would read every owner of the cosmetic.
     */
    public long ownerCount(CosmeticFamily family, long id) {
        return ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT ordinal FROM " + family.ownersTable() + " WHERE id = {id:UInt64} ORDER BY ordinal DESC LIMIT 1",
                Map.of("id", id))).stream().findFirst().map((row) -> row.getLong("ordinal")).orElse(0L);
    }
}

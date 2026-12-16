package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Owner pages of one skin or cape. Pages are an {@code ordinal}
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
     * @param ordinal the owner's 1-based position in discovery order
     */
    public record Owner(long pid, Instant at, long ordinal) {}

    /**
     * Reads {@code limit} owners starting {@code offset} owners from the chosen end. Newest first
     * counts down from the highest ordinal, oldest first up from 1. Past the last owner the page is
     * short or empty.
     */
	public List<Owner> page(CosmeticFamily family, long id, long uniqueOwners, Order order, long offset, int limit) {
		if (offset >= uniqueOwners) {
			return List.of();
		}
		long highest = order == Order.OLDEST_FIRST ? Math.min(uniqueOwners, offset + limit) : uniqueOwners - offset;
		long lowest = order == Order.OLDEST_FIRST ? offset + 1 : Math.max(1, highest - limit + 1);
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
}

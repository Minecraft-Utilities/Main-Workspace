package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reads of the {@code skin_totals} table that the refresh scheduler needs.
 */
@Repository
public class SkinTotalsRepository {
    private static final String METRIC_NAME = "skin-totals";

    private final Client client;

    public SkinTotalsRepository(Client client) {
        this.client = client;
    }

    /**
     * The skins that at least {@code minimumUniqueOwners} players have ever worn. The table is a
     * SummingMergeTree, so unmerged parts are summed here rather than trusted to be one row per id.
     */
    public Set<Long> skinIdsWithUniqueOwners(long minimumUniqueOwners) {
        Set<Long> ids = new HashSet<>();
        ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT id FROM skin_totals GROUP BY id HAVING sum(unique_owners) >= {minimum:Int64}",
                Map.of("minimum", minimumUniqueOwners)))
                .forEach((row) -> ids.add(row.getLong("id")));
        return ids;
    }
}

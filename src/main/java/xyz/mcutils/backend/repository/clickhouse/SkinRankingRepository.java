package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reads of the {@code skin_ranking} snapshot that the refresh scheduler needs.
 */
@Repository
public class SkinRankingRepository {
    private static final String METRIC_NAME = "skin-ranking";

    private final Client client;

    public SkinRankingRepository(Client client) {
        this.client = client;
    }

    /**
     * The skins that at least {@code minimumUniqueOwners} players have ever worn, as of the last ranking
     * refresh. The snapshot holds only the top 10,000 skins, so a minimum below the owner count at that
     * cut-off returns just the ranked skins.
     */
    public Set<Long> skinIdsWithUniqueOwners(long minimumUniqueOwners) {
        Set<Long> ids = new HashSet<>();
        ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(
                "SELECT id FROM skin_ranking WHERE value >= {minimum:Int64}",
                Map.of("minimum", minimumUniqueOwners)))
                .forEach((row) -> ids.add(row.getLong("id")));
        return ids;
    }
}

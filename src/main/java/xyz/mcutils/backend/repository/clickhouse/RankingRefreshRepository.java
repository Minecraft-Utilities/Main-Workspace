package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.util.List;

/**
 * The state of the refreshable materialized views that rebuild the ClickHouse rankings, read from
 * {@code system.view_refreshes}. A refresh that fails leaves the previous ranking in place, so this
 * is the only place the failure shows.
 */
@Repository
public class RankingRefreshRepository {
    private final Client client;

    public RankingRefreshRepository(Client client) {
        this.client = client;
    }

    /**
     * @param view                the refreshable view's name
     * @param lastSuccessEpochSeconds 0 if it never succeeded
     * @param lastDurationMillis  how long the last successful refresh took, 0 if none
     * @param failing             whether the latest attempt ended in an exception
     */
    public record RefreshState(String view, long lastSuccessEpochSeconds, long lastDurationMillis, boolean failing) {}

    public List<RefreshState> refreshes() {
        return ClickHouseQueryTimer.time("ranking-refresh", () -> this.client.queryAll("""
                SELECT view,
                       ifNull(toUnixTimestamp(last_success_time), 0) AS last_success,
                       ifNull(last_success_duration_ms, 0) AS last_duration,
                       exception != '' AS failing
                FROM system.view_refreshes WHERE database = currentDatabase()
                """)).stream()
                .map((row) -> new RefreshState(row.getString("view"), row.getLong("last_success"), row.getLong("last_duration"), row.getBoolean("failing")))
                .toList();
    }
}

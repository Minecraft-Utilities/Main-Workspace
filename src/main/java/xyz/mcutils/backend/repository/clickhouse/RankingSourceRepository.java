package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.client.api.query.Records;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * Full scans of the derived tables, used only to rebuild the Redis rankings from scratch. Rows are
 * streamed in chunks, so a ranking of millions of entries never sits in memory at once.
 */
@Repository
public class RankingSourceRepository {
    private static final String METRIC_NAME = "ranking-source";
    private static final int CHUNK_SIZE = 5_000;

    private final Client client;
    private final long queryTimeoutMillis;

    public RankingSourceRepository(Client client, @Value("${mc-utils.clickhouse.long-query-timeout-ms}") long queryTimeoutMillis) {
        this.client = client;
        this.queryTimeoutMillis = queryTimeoutMillis;
    }

    /**
     * Unique owners per skin, leaving out skins with a single owner.
     */
    public void streamSkinOwners(Consumer<List<Ranked<Long>>> sink) {
        stream("SELECT id, toInt64(sum(unique_owners)) AS value FROM skin_totals GROUP BY id HAVING value > 1", sink);
    }

    public void streamCapeOwners(Consumer<List<Ranked<Long>>> sink) {
        stream("SELECT id, toInt64(sum(unique_owners)) AS value FROM cape_totals GROUP BY id", sink);
    }

    public void streamNameChanges(Consumer<List<Ranked<Long>>> sink) {
        stream("SELECT pid AS id, toInt64(sum(changes)) AS value FROM player_name_changes GROUP BY pid", sink);
    }

    /**
     * The newest skins by first sighting, as many as the Redis ranking keeps.
     */
    public void streamLatestSkins(int limit, Consumer<List<Ranked<Long>>> sink) {
        stream("SELECT id, toUnixTimestamp64Milli(at) AS value FROM skin_firsts ORDER BY value DESC, id LIMIT " + limit, sink);
    }

    private void stream(String sql, Consumer<List<Ranked<Long>>> sink) {
        QuerySettings settings = new QuerySettings();
        settings.setNetworkTimeout(this.queryTimeoutMillis, ChronoUnit.MILLIS);
        ClickHouseQueryTimer.time(METRIC_NAME, () -> {
            try (Records records = this.client.queryRecords(sql, settings).get()) {
                List<Ranked<Long>> chunk = new ArrayList<>(CHUNK_SIZE);
                for (GenericRecord record : records) {
                    chunk.add(new Ranked<>(record.getLong("id"), record.getLong("value")));
                    if (chunk.size() == CHUNK_SIZE) {
                        sink.accept(chunk);
                        chunk = new ArrayList<>(CHUNK_SIZE);
                    }
                }
                if (!chunk.isEmpty()) {
                    sink.accept(chunk);
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while reading " + sql, exception);
            } catch (ExecutionException exception) {
                throw new IllegalStateException("Cannot read " + sql, exception.getCause());
            } catch (Exception exception) {
                throw new IllegalStateException("Cannot read " + sql, exception);
            }
            return null;
        });
    }
}

package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.RowBinaryWriter;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ExecutionException;

/**
 * Appends refresh check outcomes to the {@code refresh_checks} table.
 */
@Repository
public class RefreshCheckRepository {
    private static final List<String> COLUMNS = List.of("pid", "at", "changed", "since_last_s");

    private final Client client;
    private final long insertTimeoutMillis;

    public RefreshCheckRepository(Client client, @Value("${mc-utils.clickhouse.long-query-timeout-ms}") long insertTimeoutMillis) {
        this.client = client;
        this.insertTimeoutMillis = insertTimeoutMillis;
    }

    /**
     * One completed check of a player.
     *
     * @param sinceLastSeconds seconds since the player's previous check, or null when that moment is unknown
     */
    public record RefreshCheck(long pid, Instant at, boolean changed, @Nullable Long sinceLastSeconds) {}

    /**
     * Inserts the checks in one statement.
     *
     * @throws IllegalStateException if ClickHouse rejects or cannot receive the insert
     */
    public void insertAll(List<RefreshCheck> checks) {
        if (checks.isEmpty()) {
            return;
        }
        RowBinaryWriter writer = new RowBinaryWriter();
        for (RefreshCheck check : checks) {
            writer.writeInt64(check.pid())
                    .writeInt32((int) check.at().getEpochSecond())
                    .writeInt8(check.changed() ? 1 : 0);
            if (check.sinceLastSeconds() == null) {
                writer.writeNull();
            } else {
                writer.writeNotNull().writeInt32((int) Math.clamp(check.sinceLastSeconds(), 0, 0xFFFF_FFFFL));
            }
        }
        InsertSettings settings = new InsertSettings().serverSetting("async_insert", "0");
        settings.setNetworkTimeout(this.insertTimeoutMillis, ChronoUnit.MILLIS);
        try {
            this.client.insert("refresh_checks", COLUMNS, writer::writeTo, ClickHouseFormat.RowBinary, settings).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while inserting refresh checks", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Cannot insert refresh checks into ClickHouse", exception.getCause());
        }
    }
}

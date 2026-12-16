package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.ClientConfigProperties;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.client.api.query.Records;
import org.postgresql.PGConnection;
import org.postgresql.copy.PGCopyOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutionException;

/**
 * Publishes a complete snapshot before the web server starts. The COPY and completion marker
 * commit on the advisory lock connection, so losing the lock discards the unfinished snapshot.
 * Writers can still append to the outbox while the relay is paused.
 */
@Component
public class EventReadBackfill implements SmartInitializingSingleton {
	private static final Logger LOGGER = LoggerFactory.getLogger(EventReadBackfill.class);
	private final JdbcTemplate jdbc;
	private final Client client;
	private final JsonMapper mapper;
	private final RelayLock lock;
	private final EventRelay relay;
	private final long timeoutMillis;

	public EventReadBackfill(JdbcTemplate jdbc, Client client, JsonMapper mapper, RelayLock lock,
			EventRelay relay,
			@Value("${mc-utils.clickhouse.long-query-timeout-ms}") long timeoutMillis) {
		this.jdbc = jdbc;
		this.client = client;
		this.mapper = mapper;
		this.lock = lock;
		this.relay = relay;
		this.timeoutMillis = timeoutMillis;
	}

	@Override
	public void afterSingletonsInstantiated() {
		try {
			while (!ready()) {
				if (lock.runLocked(this::snapshot).orElse(false)) {
					relay.catchUp();
					return;
				}
				Thread.sleep(1000);
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted waiting for the event snapshot", exception);
		} catch (SQLException exception) {
			throw new IllegalStateException("Could not initialize event reads", exception);
		}
	}

	private boolean ready() {
		return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT FROM event_read_snapshot)", Boolean.class));
	}

	private boolean snapshot(Connection connection) throws SQLException {
		if (ready()) {
			return false;
		}
		long boundary = relay.snapshotBoundary(connection);
		LOGGER.info("Building event read snapshot through batch {}", boundary);
		try (var statement = connection.createStatement()) {
			statement.execute("SET LOCAL statement_timeout = 0");
			statement.execute("SET LOCAL idle_in_transaction_session_timeout = 0");
			statement.execute("TRUNCATE player_history_read, cosmetic_read");
			copyHistories(connection, boundary);
			for (CosmeticFamily family : CosmeticFamily.values()) {
				LOGGER.info("Copying {} counts and first owners through batch {}", family, boundary);
				copyCosmetics(connection, boundary, family);
			}
			statement.executeUpdate("INSERT INTO event_read_snapshot (batch) VALUES (" + boundary + ")");
		}
		connection.commit();
		LOGGER.info("Published event read snapshot through batch {}", boundary);
		return true;
	}

	private void copyHistories(Connection connection, long boundary) throws SQLException {
		String query = """
				SELECT pid, toInt16(kind) AS code, id, toUnixTimestamp64Milli(at) AS atMillis,
				       variantElement(value, 'Int64') AS cosmetic, variantElement(value, 'String') AS username
				FROM events WHERE batch <= %d ORDER BY pid SETTINGS optimize_read_in_order = 1, max_threads = 2
				""".formatted(boundary);
		try (Records records = stream(query);
				BufferedWriter writer = copy(connection, "player_history_read (pid, skins, capes, names, batch)")) {
			long pid = 0;
			PlayerHistory.Builder builder = null;
			for (GenericRecord row : records) {
				long next = row.getLong("pid");
				if (builder == null || pid != next) {
					if (builder != null) {
						writeHistory(writer, pid, builder.build(), boundary);
					}
					pid = next;
					builder = new PlayerHistory.Builder();
				}
				builder.add(EventKind.fromCode(row.getShort("code")), row.getLong("id"), row.getLong("atMillis"),
						row.hasValue("cosmetic") ? row.getLong("cosmetic") : null,
						row.hasValue("username") ? row.getString("username") : null);
			}
			if (builder != null) {
				writeHistory(writer, pid, builder.build(), boundary);
			}
		} catch (Exception exception) {
			throw new SQLException("Cannot copy player histories", exception);
		}
	}

	private void writeHistory(BufferedWriter writer, long pid, PlayerHistory history, long batch) throws IOException {
		writer.write(pid + "\t" + mapper.writeValueAsString(history.skins()) + "\t"
				+ mapper.writeValueAsString(history.capes()) + "\t" + mapper.writeValueAsString(history.names())
				+ "\t" + batch + "\n");
	}

	private void copyCosmetics(Connection connection, long boundary, CosmeticFamily family) throws SQLException {
		String query = """
				SELECT id, coalesce(owners, 0) AS uniques, coalesce(wearing, 0) AS current_count,
				       pid, toUnixTimestamp64Milli(at) AS firstMillis
				FROM (SELECT id, sum(unique_owners) AS owners, sum(current_owners) AS wearing
				      FROM %s GROUP BY id ORDER BY id) AS totals
				FULL OUTER JOIN %s USING (id)
				SETTINGS optimize_aggregation_in_order = 1, join_algorithm = 'full_sorting_merge',
				         join_use_nulls = 1, max_threads = 2
				""".formatted(family.totalsTable(), family.firstsTable());
		try (Records records = stream(query);
				BufferedWriter writer = copy(connection,
						"cosmetic_read (kind, id, unique_owners, current_owners, first_pid, first_at, batch)")) {
			for (GenericRecord row : records) {
				String first = row.hasValue("pid")
						? row.getLong("pid") + "\t" + Instant.ofEpochMilli(row.getLong("firstMillis")) : "\t";
				writer.write(family.code() + "\t" + row.getLong("id") + "\t" + row.getLong("uniques")
						+ "\t" + row.getLong("current_count") + "\t" + first + "\t" + boundary + "\n");
			}
		} catch (Exception exception) {
			throw new SQLException("Cannot copy " + family + " totals", exception);
		}
	}

	private Records stream(String query) throws ExecutionException, InterruptedException {
		QuerySettings settings = new QuerySettings();
		settings.setNetworkTimeout(timeoutMillis, ChronoUnit.MILLIS);
		// Native block compression avoids decoding the HTTP LZ4 stream one scalar at a time.
		settings.setOption(ClientConfigProperties.USE_HTTP_COMPRESSION.getKey(), false);
		try {
			return client.queryRecords(query, settings).get();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw exception;
		}
	}

	private static BufferedWriter copy(Connection connection, String target) throws SQLException {
		// JSON escapes control characters. Using them as CSV separators keeps JSON backslashes intact.
		String sql = "COPY " + target + " FROM STDIN WITH (FORMAT csv, DELIMITER E'\\t', QUOTE E'\\x01')";
		return new BufferedWriter(new OutputStreamWriter(new PGCopyOutputStream(
				connection.unwrap(PGConnection.class), sql, 65536), StandardCharsets.UTF_8));
	}
}

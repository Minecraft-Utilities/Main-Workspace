package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.event.PlayerHistory;
import xyz.mcutils.backend.event.PlayerHistory.Entry;
import xyz.mcutils.backend.event.StoredEvent;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A player's first cosmetic sightings and complete name sequence share one batch watermark.
 */
@Repository
public class PlayerHistoryRepository {
	private static final TypeReference<List<Entry<Long>>> COSMETICS = new TypeReference<>() {};
	private static final TypeReference<List<Entry<String>>> NAMES = new TypeReference<>() {};

	private final JdbcTemplate jdbc;
	private final JsonMapper mapper;

	public PlayerHistoryRepository(JdbcTemplate jdbc, JsonMapper mapper) {
		this.jdbc = jdbc;
		this.mapper = mapper;
	}

	/**
	 * A player waiting for the first relay batch has no history yet.
	 */
	public Map<Long, PlayerHistory> histories(Collection<Long> pids) {
		Map<Long, PlayerHistory> histories = new HashMap<>();
		if (!pids.isEmpty()) {
			jdbc.query("SELECT pid, skins, capes, names FROM player_history_read WHERE pid = ANY(?::bigint[])",
					result -> {
						histories.put(result.getLong("pid"), new PlayerHistory(
								mapper.readValue(result.getString("skins"), COSMETICS),
								mapper.readValue(result.getString("capes"), COSMETICS),
								mapper.readValue(result.getString("names"), NAMES)));
					}, pids.stream().mapToLong(Long::longValue).toArray());
		}
		return histories;
	}

	/**
	 * The relay serializes writers. A replay may see its own events in the stored history,
	 * so the batch guard must reject the entire merged row.
	 */
	public void apply(long batch, List<StoredEvent> events) {
		Map<Long, PlayerHistory.Builder> changes = new HashMap<>();
		for (StoredEvent event : events) {
			changes.computeIfAbsent(event.pid(), ignored -> new PlayerHistory.Builder()).add(event);
		}
		Map<Long, PlayerHistory> previous = histories(changes.keySet());
		jdbc.batchUpdate("""
				INSERT INTO player_history_read (pid, skins, capes, names, batch)
				VALUES (?, ?::jsonb, ?::jsonb, ?::jsonb, ?)
				ON CONFLICT (pid) DO UPDATE SET skins = excluded.skins, capes = excluded.capes,
					names = excluded.names, batch = excluded.batch
				WHERE player_history_read.batch < excluded.batch
				""", changes.entrySet(), 1000, (statement, change) -> {
			long pid = change.getKey();
			PlayerHistory history = change.getValue().merge(previous.getOrDefault(pid, PlayerHistory.EMPTY));
			statement.setLong(1, pid);
			statement.setString(2, mapper.writeValueAsString(history.skins()));
			statement.setString(3, mapper.writeValueAsString(history.capes()));
			statement.setString(4, mapper.writeValueAsString(history.names()));
			statement.setLong(5, batch);
		});
	}
}

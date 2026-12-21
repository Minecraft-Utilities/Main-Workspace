package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.event.PlayerHistory;
import xyz.mcutils.backend.event.PlayerHistory.Entry;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a player's cosmetic first sightings and name log from the first-seen tables.
 */
@Repository
public class PlayerHistoryRepository {
	private static final String HISTORIES = """
			SELECT f.pid, 0 AS kind, f.skin_id AS value_id, NULL::text AS name, f.first_at AS at, f.skin_id AS sort_id
			FROM player_skin_first f WHERE f.pid = ANY(?::bigint[])
			UNION ALL
			SELECT f.pid, 1, f.cape_id, NULL::text, f.first_at, f.cape_id
			FROM player_cape_first f WHERE f.pid = ANY(?::bigint[])
			UNION ALL
			SELECT n.pid, 2, NULL::bigint, n.name, n.at, n.id
			FROM player_name_log n WHERE n.pid = ANY(?::bigint[])
			ORDER BY pid, kind, at, sort_id
			""";

	private final JdbcTemplate jdbc;

	public PlayerHistoryRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * A player with no rows in any table has no history, so the result omits nothing the caller
	 * needs: callers default a missing pid to {@link PlayerHistory#EMPTY}.
	 */
	public Map<Long, PlayerHistory> histories(Collection<Long> pids) {
		Map<Long, PlayerHistory> histories = new HashMap<>();
		if (pids.isEmpty()) {
			return histories;
		}
		long[] pidArray = pids.stream().mapToLong(Long::longValue).toArray();
		Map<Long, List<Entry<Long>>> skins = new HashMap<>();
		Map<Long, List<Entry<Long>>> capes = new HashMap<>();
		Map<Long, List<Entry<String>>> names = new HashMap<>();
		jdbc.query(HISTORIES, result -> {
			long pid = result.getLong("pid");
			int kind = result.getInt("kind");
			if (kind == 2) {
				names.computeIfAbsent(pid, (ignored) -> new ArrayList<>()).add(new Entry<>(
						result.getObject("at", OffsetDateTime.class).toInstant(), result.getString("name")));
			} else {
				Entry<Long> entry = new Entry<>(
						result.getObject("at", OffsetDateTime.class).toInstant(), result.getLong("value_id"));
				(kind == 0 ? skins : capes).computeIfAbsent(pid, (ignored) -> new ArrayList<>()).add(entry);
			}
		}, pidArray, pidArray, pidArray);
		for (Long pid : pids) {
			histories.put(pid, new PlayerHistory(
					skins.getOrDefault(pid, List.of()),
					capes.getOrDefault(pid, List.of()),
					names.getOrDefault(pid, List.of())));
		}
		return histories;
	}
}

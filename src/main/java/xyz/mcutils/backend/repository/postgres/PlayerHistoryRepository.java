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
	private static final String SKIN_FIRSTS = """
			SELECT pid, skin_id AS cosmetic_id, first_at FROM player_skin_first
			WHERE pid = ANY(?::bigint[]) ORDER BY first_at, skin_id
			""";
	private static final String CAPE_FIRSTS = """
			SELECT pid, cape_id AS cosmetic_id, first_at FROM player_cape_first
			WHERE pid = ANY(?::bigint[]) ORDER BY first_at, cape_id
			""";
	private static final String NAME_LOG = """
			SELECT pid, name, at FROM player_name_log
			WHERE pid = ANY(?::bigint[]) ORDER BY at, id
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
		Map<Long, List<Entry<Long>>> skins = cosmeticFirsts(SKIN_FIRSTS, pidArray);
		Map<Long, List<Entry<Long>>> capes = cosmeticFirsts(CAPE_FIRSTS, pidArray);
		Map<Long, List<Entry<String>>> names = nameLog(pidArray);
		for (Long pid : pids) {
			histories.put(pid, new PlayerHistory(
					skins.getOrDefault(pid, List.of()),
					capes.getOrDefault(pid, List.of()),
					names.getOrDefault(pid, List.of())));
		}
		return histories;
	}

	private Map<Long, List<Entry<Long>>> cosmeticFirsts(String sql, long[] pids) {
		Map<Long, List<Entry<Long>>> firsts = new HashMap<>();
		jdbc.query(sql, result -> {
			firsts.computeIfAbsent(result.getLong("pid"), (ignored) -> new ArrayList<>()).add(new Entry<>(
					result.getObject("first_at", OffsetDateTime.class).toInstant(), result.getLong("cosmetic_id")));
		}, pids);
		return firsts;
	}

	private Map<Long, List<Entry<String>>> nameLog(long[] pids) {
		Map<Long, List<Entry<String>>> names = new HashMap<>();
		jdbc.query(NAME_LOG, result -> {
			names.computeIfAbsent(result.getLong("pid"), (ignored) -> new ArrayList<>()).add(new Entry<>(
					result.getObject("at", OffsetDateTime.class).toInstant(), result.getString("name")));
		}, pids);
		return names;
	}
}

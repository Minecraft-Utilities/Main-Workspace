package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Applies one player change to the first-seen, owner-count, log and stats tables. Runs inside the caller's
 * transaction: the per-player advisory lock is released at commit, so every change for one player is applied
 * in turn.
 */
@Repository
public class PlayerFirstSeenRepository {
	private static final short SKIN_KIND = CosmeticFamily.SKIN.code();
	private static final short CAPE_KIND = CosmeticFamily.CAPE.code();

	private static final String LOCK_PLAYER = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
	private static final String INSERT_SKIN_FIRST = """
			INSERT INTO player_skin_first (pid, skin_id, first_at) VALUES (?, ?, ?)
			ON CONFLICT DO NOTHING
			""";
	private static final String INSERT_CAPE_FIRST = """
			INSERT INTO player_cape_first (pid, cape_id, first_at) VALUES (?, ?, ?)
			ON CONFLICT DO NOTHING
			""";
	private static final String INSERT_SKIN_EQUIP = """
			INSERT INTO skin_equip_log (skin_id, pid, at)
			SELECT ?, ?, ?
			WHERE NOT EXISTS (SELECT 1 FROM skin_equip_log WHERE skin_id = ? AND pid = ? AND at = ?)
			""";
	private static final String HAS_NAME = "SELECT EXISTS (SELECT 1 FROM player_name_log WHERE pid = ?)";
	private static final String INSERT_NAME = """
			INSERT INTO player_name_log (pid, name, at)
			SELECT ?, ?, ?
			WHERE NOT EXISTS (SELECT 1 FROM player_name_log WHERE pid = ? AND name = ? AND at = ?)
			""";
	private static final String UPSERT_COSMETIC = """
			INSERT INTO cosmetic_read (kind, id, unique_owners, current_owners, first_pid, first_at)
			VALUES (?, ?, ?, ?, ?, ?)
			ON CONFLICT (kind, id) DO UPDATE SET
				unique_owners = cosmetic_read.unique_owners + excluded.unique_owners,
				current_owners = cosmetic_read.current_owners + excluded.current_owners,
				first_pid = CASE WHEN excluded.first_at IS NOT NULL
					AND (cosmetic_read.first_at IS NULL OR excluded.first_at < cosmetic_read.first_at)
					THEN excluded.first_pid ELSE cosmetic_read.first_pid END,
				first_at = CASE WHEN excluded.first_at IS NOT NULL
					AND (cosmetic_read.first_at IS NULL OR excluded.first_at < cosmetic_read.first_at)
					THEN excluded.first_at ELSE cosmetic_read.first_at END
			""";
	private static final String BUMP_MINUTE = """
			INSERT INTO stats_minutely (minute, players, skins, capes, name_changes) VALUES (?, ?, ?, ?, ?)
			ON CONFLICT (minute) DO UPDATE SET
				players = stats_minutely.players + excluded.players,
				skins = stats_minutely.skins + excluded.skins,
				capes = stats_minutely.capes + excluded.capes,
				name_changes = stats_minutely.name_changes + excluded.name_changes
			""";
	private static final String BUMP_TOTALS = """
			UPDATE stats_totals SET players = players + ?, skins = skins + ?, capes = capes + ?,
				name_changes = name_changes + ?
			WHERE id = 1
			""";

	private final JdbcTemplate jdbc;

	public PlayerFirstSeenRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Replaying the same equip (same player, skin and instant) changes nothing: the equip log row is the guard
	 * for every counter this change moves.
	 */
	public void onSkinChanged(long pid, Long previousSkinId, long skinId, Instant at) {
		lockPlayer(pid);
		applySkinChange(pid, previousSkinId, skinId, at);
	}

	/**
	 * A null {@code capeId} is a removal, which only lowers the previous cape's current owners.
	 */
	public void onCapeChanged(long pid, Long previousCapeId, Long capeId, Instant at) {
		lockPlayer(pid);
		applyCapeChange(pid, previousCapeId, capeId, at);
	}

	public void onNameChanged(long pid, String name, Instant at) {
		lockPlayer(pid);
		appendName(pid, name, at);
	}

	/**
	 * The creation changes nothing when its name row already exists, so a replayed creation is a no-op.
	 */
	public void onPlayerCreated(long pid, Long skinId, Long capeId, String name, Instant at) {
		lockPlayer(pid);
		if (!appendName(pid, name, at)) {
			return;
		}
		if (skinId != null) {
			applySkinChange(pid, null, skinId, at);
		}
		applyCapeChange(pid, null, capeId, at);
	}

	private void applySkinChange(long pid, Long previousSkinId, long skinId, Instant at) {
		OffsetDateTime when = toOffset(at);
		if (jdbc.update(INSERT_SKIN_EQUIP, skinId, pid, when, skinId, pid, when) == 0) {
			return;
		}
		boolean firstSeen = jdbc.update(INSERT_SKIN_FIRST, pid, skinId, when) == 1;
		List<CosmeticDelta> deltas = new ArrayList<>();
		deltas.add(new CosmeticDelta(SKIN_KIND, skinId, firstSeen ? 1 : 0, 1,
				firstSeen ? pid : null, firstSeen ? when : null));
		if (previousSkinId != null) {
			deltas.add(new CosmeticDelta(SKIN_KIND, previousSkinId, 0, -1, null, null));
		}
		applyCosmeticDeltas(deltas);
		bumpStats(at, 0, firstSeen ? 1 : 0, 0, 0);
	}

	private void applyCapeChange(long pid, Long previousCapeId, Long capeId, Instant at) {
		List<CosmeticDelta> deltas = new ArrayList<>();
		long newCapes = 0;
		if (capeId != null) {
			OffsetDateTime when = toOffset(at);
			boolean firstSeen = jdbc.update(INSERT_CAPE_FIRST, pid, capeId, when) == 1;
			newCapes = firstSeen ? 1 : 0;
			deltas.add(new CosmeticDelta(CAPE_KIND, capeId, firstSeen ? 1 : 0, 1,
					firstSeen ? pid : null, firstSeen ? when : null));
		}
		if (previousCapeId != null) {
			deltas.add(new CosmeticDelta(CAPE_KIND, previousCapeId, 0, -1, null, null));
		}
		applyCosmeticDeltas(deltas);
		bumpStats(at, 0, 0, newCapes, 0);
	}

	/**
	 * Returns whether a row was appended. A player's first name is the creation and counts as a player; every
	 * later name counts as a name change.
	 */
	private boolean appendName(long pid, String name, Instant at) {
		OffsetDateTime when = toOffset(at);
		boolean newPlayer = !jdbc.queryForObject(HAS_NAME, Boolean.class, pid);
		if (jdbc.update(INSERT_NAME, pid, name, when, pid, name, when) == 0) {
			return false;
		}
		bumpStats(at, newPlayer ? 1 : 0, 0, 0, newPlayer ? 0 : 1);
		return true;
	}

	/**
	 * Sorted by (kind, id) so concurrent changes for different players lock the same cosmetic rows in the same
	 * order and cannot deadlock.
	 */
	private void applyCosmeticDeltas(List<CosmeticDelta> deltas) {
		deltas.sort(Comparator.comparingInt(CosmeticDelta::kind).thenComparingLong(CosmeticDelta::id));
		for (CosmeticDelta delta : deltas) {
			jdbc.update(UPSERT_COSMETIC, delta.kind(), delta.id(), delta.uniqueDelta(), delta.currentDelta(),
					delta.firstPid(), delta.firstAt());
		}
	}

	/**
	 * A zero change writes nothing, so an unchanged replay leaves no empty minute row.
	 */
	private void bumpStats(Instant at, long players, long skins, long capes, long nameChanges) {
		if (players + skins + capes + nameChanges == 0) {
			return;
		}
		jdbc.update(BUMP_MINUTE, at.truncatedTo(ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC),
				players, skins, capes, nameChanges);
		jdbc.update(BUMP_TOTALS, players, skins, capes, nameChanges);
	}

	private void lockPlayer(long pid) {
		jdbc.queryForObject(LOCK_PLAYER, Object.class, "player-first-seen:" + pid);
	}

	private static OffsetDateTime toOffset(Instant at) {
		return at.atOffset(ZoneOffset.UTC);
	}

	/**
	 * A delta with {@code firstPid} and {@code firstAt} set is the first-seen insert; the upsert only
	 * takes them when they are present, so ownership deltas leave the first owner alone.
	 */
	private record CosmeticDelta(short kind, long id, long uniqueDelta, long currentDelta, Long firstPid,
			OffsetDateTime firstAt) {}
}

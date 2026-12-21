package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.model.domain.skin.VanillaSkinTextureIds;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Reads the first-seen read models in full, so the Redis rankings can be rebuilt from Postgres. Rows are
 * streamed through a cursor in chunks, so a ranking of millions of entries never sits in memory at once.
 */
@Repository
@Transactional(readOnly = true)
public class RankingSourceRepository {
	private static final int CHUNK_SIZE = 5_000;
	private static final String COSMETIC_OWNERS = """
			SELECT id, unique_owners AS value FROM cosmetic_read
			WHERE kind = ? AND unique_owners >= ?
			""";
	// Redis breaks score ties by descending member bytes, including at the last visible page.
	private static final String NAME_CHANGES = """
			SELECT pid AS id, changes AS value FROM player_name_change_counts
			ORDER BY changes DESC, pid::text COLLATE "C" DESC LIMIT ?
			""";
	private static final String LATEST_COSMETICS = """
			SELECT id, floor(extract(epoch FROM first_at) * 1000)::bigint AS value FROM cosmetic_read
			WHERE kind = ? AND first_at IS NOT NULL
			ORDER BY first_at DESC, id LIMIT ?
			""";
	private static final String TRENDING_SKINS = """
			SELECT skin_id AS id, count(DISTINCT pid) AS value FROM skin_equip_log
			WHERE at >= ? AND skin_id NOT IN (
				SELECT id FROM skins WHERE texture_id IN (SELECT convert_to(texture, 'UTF8') FROM unnest(?::text[]) AS texture))
			GROUP BY skin_id
			ORDER BY value DESC, id LIMIT ?
			""";
	private static final String DELETE_EQUIPS_BEFORE = "DELETE FROM skin_equip_log WHERE at < ?";
	private static final String DIRTY_COSMETICS = """
			SELECT d.seq, d.kind, d.id, c.unique_owners, c.first_at
			FROM cosmetic_rank_dirty d
			LEFT JOIN cosmetic_read c ON c.kind = d.kind AND c.id = d.id
			ORDER BY d.seq
			LIMIT ?
			""";
	private static final String DELETE_DIRTY_COSMETICS = "DELETE FROM cosmetic_rank_dirty WHERE seq = ANY(?::bigint[])";

	private final JdbcTemplate jdbc;

	public RankingSourceRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Owners per cosmetic of one family, from the counters the first-seen path keeps.
	 *
	 * @param minimumOwners the smallest owner count that is streamed
	 */
	public void streamCosmeticOwners(CosmeticFamily family, long minimumOwners, Consumer<List<Ranked<Long>>> sink) {
		stream(COSMETIC_OWNERS, sink, family.code(), minimumOwners);
	}

	public void streamNameChanges(int limit, Consumer<List<Ranked<Long>>> sink) {
		stream(NAME_CHANGES, sink, limit);
	}

	/**
	 * The newest cosmetics by first sighting, as many as the Redis ranking keeps. The value is epoch milliseconds.
	 */
	public void streamLatestCosmetics(CosmeticFamily family, int limit, Consumer<List<Ranked<Long>>> sink) {
		stream(LATEST_COSMETICS, sink, family.code(), limit);
	}

	/**
	 * Distinct players who equipped each skin since {@code since}, leaving out the vanilla skins.
	 */
	public void streamTrendingSkins(Instant since, int limit, Consumer<List<Ranked<Long>>> sink) {
		String[] vanillaTextureIds = VanillaSkinTextureIds.ALL.toArray(String[]::new);
		stream(TRENDING_SKINS, sink, since.atOffset(ZoneOffset.UTC), vanillaTextureIds, limit);
	}

	/**
	 * Drops equip rows no trending window reads any more. Writes, so it overrides the class-level read-only transaction.
	 */
	@Transactional
	public void deleteSkinEquipsBefore(Instant cutoff) {
		this.jdbc.update(DELETE_EQUIPS_BEFORE, cutoff.atOffset(ZoneOffset.UTC));
	}

	/**
	 * One changed cosmetic together with its current read-model row. A missing row means the cosmetic is no
	 * longer ranked.
	 */
	public record DirtyCosmetic(long seq, short kind, long id, Long uniqueOwners, Instant firstAt) {}

	/**
	 * The oldest queued cosmetic changes and the current values of their rows, so applying a change is an
	 * idempotent absolute write rather than a replay of deltas.
	 */
	public List<DirtyCosmetic> dirtyCosmetics(int limit) {
		List<DirtyCosmetic> rows = new ArrayList<>();
		this.jdbc.query(DIRTY_COSMETICS, (ResultSet row) -> {
			OffsetDateTime firstAt = row.getObject("first_at", OffsetDateTime.class);
			rows.add(new DirtyCosmetic(
					row.getLong("seq"),
					row.getShort("kind"),
					row.getLong("id"),
					row.getObject("unique_owners", Long.class),
					firstAt == null ? null : firstAt.toInstant()));
		}, limit);
		return rows;
	}

	@Transactional
	public void deleteDirtyCosmetics(List<Long> seqs) {
		if (seqs.isEmpty()) {
			return;
		}
		long[] values = seqs.stream().mapToLong(Long::longValue).toArray();
		this.jdbc.update(DELETE_DIRTY_COSMETICS, new Object[]{values});
	}

	private void stream(String sql, Consumer<List<Ranked<Long>>> sink, Object... arguments) {
		PreparedStatementCreator creator = (connection) -> {
			PreparedStatement statement = connection.prepareStatement(sql);
			statement.setFetchSize(CHUNK_SIZE);
			new ArgumentPreparedStatementSetter(arguments).setValues(statement);
			return statement;
		};
		List<Ranked<Long>> chunk = new ArrayList<>(CHUNK_SIZE);
		RowCallbackHandler collect = (ResultSet row) -> {
			chunk.add(new Ranked<>(row.getLong("id"), row.getLong("value")));
			if (chunk.size() == CHUNK_SIZE) {
				sink.accept(List.copyOf(chunk));
				chunk.clear();
			}
		};
		this.jdbc.query(creator, collect);
		if (!chunk.isEmpty()) {
			sink.accept(List.copyOf(chunk));
		}
	}
}

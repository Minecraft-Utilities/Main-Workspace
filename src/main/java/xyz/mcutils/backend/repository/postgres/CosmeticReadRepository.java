package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.event.RelayBatchBuilder.CosmeticRows;
import xyz.mcutils.backend.event.RelayBatchBuilder.FirstRow;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Counts and first owners advance together once all owner ordinals are queryable.
 */
@Repository
public class CosmeticReadRepository {
	private final JdbcTemplate jdbc;

	public CosmeticReadRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public record FirstOwner(long pid, Instant at) {}

	public record Counts(long uniqueOwners, long currentOwners, Optional<FirstOwner> firstOwner) {}

	/**
	 * Older imported totals may have no recorded first owner.
	 */
	public Counts counts(CosmeticFamily family, long id) {
		return jdbc.query("""
				SELECT unique_owners, current_owners, first_pid, first_at FROM cosmetic_read
				WHERE kind = ? AND id = ?
				""", result -> {
			if (!result.next()) {
				return new Counts(0, 0, Optional.empty());
			}
			Long pid = result.getObject("first_pid", Long.class);
			Optional<FirstOwner> first = pid == null ? Optional.empty()
					: Optional.of(new FirstOwner(pid, result.getObject("first_at", OffsetDateTime.class).toInstant()));
			return new Counts(result.getLong("unique_owners"), result.getLong("current_owners"), first);
		}, family.code(), id);
	}

	/**
	 * Cosmetics without a committed owner count are absent.
	 */
	public Map<Long, Long> uniqueOwners(CosmeticFamily family, Collection<Long> ids) {
		Map<Long, Long> counts = new HashMap<>();
		if (!ids.isEmpty()) {
			jdbc.query("SELECT id, unique_owners FROM cosmetic_read WHERE kind = ? AND id = ANY(?::bigint[])",
					result -> {
						counts.put(result.getLong("id"), result.getLong("unique_owners"));
					}, family.code(), ids.stream().mapToLong(Long::longValue).toArray());
		}
		return counts;
	}

	/**
	 * Uses the same per-id deltas and first owner as the ClickHouse insert. The batch guard
	 * protects additive counts from a replay, including a replay at the snapshot boundary.
	 */
	public void apply(long batch, CosmeticFamily family, CosmeticRows rows) {
		if (rows.totals().isEmpty()) {
			return;
		}
		Map<Long, FirstRow> firsts = new HashMap<>();
		rows.firsts().forEach(first -> firsts.put(first.id(), first));
		jdbc.batchUpdate("""
				INSERT INTO cosmetic_read (kind, id, unique_owners, current_owners, first_pid, first_at, batch)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (kind, id) DO UPDATE SET
					unique_owners = cosmetic_read.unique_owners + excluded.unique_owners,
					current_owners = cosmetic_read.current_owners + excluded.current_owners,
					first_pid = coalesce(cosmetic_read.first_pid, excluded.first_pid),
					first_at = coalesce(cosmetic_read.first_at, excluded.first_at),
					batch = excluded.batch
				WHERE cosmetic_read.batch < excluded.batch
				""", rows.totals(), 1000, (statement, total) -> {
			FirstRow first = firsts.get(total.id());
			statement.setShort(1, family.code());
			statement.setLong(2, total.id());
			statement.setLong(3, total.uniqueOwners());
			statement.setLong(4, total.currentOwners());
			statement.setObject(5, first == null ? null : first.pid());
			statement.setObject(6, first == null ? null : first.at().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC));
			statement.setLong(7, batch);
		});
	}
}

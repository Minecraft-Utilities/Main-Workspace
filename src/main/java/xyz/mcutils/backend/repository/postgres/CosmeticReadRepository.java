package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Per-cosmetic owner totals and first owner, maintained by {@link PlayerFirstSeenRepository} in the same
 * transaction as the first-seen rows they summarise.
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

	public record OwnerCounts(Map<Long, Long> skins, Map<Long, Long> capes) {}

	/**
	 * Owner totals of both cosmetic families in one query.
	 */
	public OwnerCounts ownerCounts(Collection<Long> skinIds, Collection<Long> capeIds) {
		Map<Long, Long> skins = new HashMap<>();
		Map<Long, Long> capes = new HashMap<>();
		if (skinIds.isEmpty() && capeIds.isEmpty()) {
			return new OwnerCounts(skins, capes);
		}
		long[] skinArray = skinIds.stream().mapToLong(Long::longValue).toArray();
		long[] capeArray = capeIds.stream().mapToLong(Long::longValue).toArray();
		jdbc.query("""
				SELECT kind, id, unique_owners FROM cosmetic_read WHERE kind = ? AND id = ANY(?::bigint[])
				UNION ALL
				SELECT kind, id, unique_owners FROM cosmetic_read WHERE kind = ? AND id = ANY(?::bigint[])
				""", result -> {
			long id = result.getLong("id");
			long owners = result.getLong("unique_owners");
			if (result.getShort("kind") == CosmeticFamily.SKIN.code()) {
				skins.put(id, owners);
			} else {
				capes.put(id, owners);
			}
		}, CosmeticFamily.SKIN.code(), skinArray, CosmeticFamily.CAPE.code(), capeArray);
		return new OwnerCounts(skins, capes);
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
}

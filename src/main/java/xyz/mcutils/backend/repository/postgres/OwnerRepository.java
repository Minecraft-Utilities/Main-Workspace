package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Owner pages of one skin or cape, in discovery order. Each page is an index range scan on
 * (cosmetic, first_at, pid), so a deep page costs about the same as the first one.
 */
@Repository
public class OwnerRepository {
	private final JdbcTemplate jdbc;

	public OwnerRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public enum Order {
		NEWEST_FIRST,
		OLDEST_FIRST
	}

	/**
	 * @param firstSeen when the player first had the cosmetic
	 */
	public record Owner(long pid, Instant firstSeen) {}

	/**
	 * Reads {@code limit} owners starting {@code offset} owners from the chosen end. Past the last owner the
	 * page is empty.
	 */
	public List<Owner> page(CosmeticFamily family, long id, Order order, long offset, int limit) {
		String table = switch (family) {
			case SKIN -> "player_skin_first";
			case CAPE -> "player_cape_first";
		};
		String column = switch (family) {
			case SKIN -> "skin_id";
			case CAPE -> "cape_id";
		};
		String direction = order == Order.OLDEST_FIRST ? "ASC" : "DESC";
		return jdbc.query("SELECT pid, first_at FROM " + table + " WHERE " + column + " = ? "
						+ "ORDER BY first_at " + direction + ", pid " + direction + " LIMIT ? OFFSET ?",
				(result, rowNumber) -> new Owner(result.getLong("pid"),
						result.getObject("first_at", OffsetDateTime.class).toInstant()),
				id, limit, offset);
	}
}

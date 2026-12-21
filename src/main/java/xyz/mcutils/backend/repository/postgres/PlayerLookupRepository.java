package xyz.mcutils.backend.repository.postgres;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.common.TextureIds;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.HotState;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves a player and its skin, cape and on-demand refresh state in one query, so the detail request does
 * not need a second round trip for the refresh schedule.
 */
@Repository
@Transactional(readOnly = true)
public class PlayerLookupRepository {
    private static final String SELECT = """
            SELECT p.pid, p.uuid, p.username, p.legacy_account, p.first_seen,
                   sk.id AS skin_id, sk.texture_id AS skin_texture_id, sk.model::text AS skin_model,
                   sk.legacy AS skin_legacy, sk.first_seen AS skin_first_seen,
                   c.id AS cape_id, c.name AS cape_name, c.texture_id AS cape_texture_id,
                   c.first_seen AS cape_first_seen,
                   (h.pid IS NOT NULL AND h.viewed_until > :now AND h.next_refresh_at < :now) AS viewed_due,
                   h.change_count, h.observed_days, h.last_updated, h.next_refresh_at, h.viewed_until
            FROM players p
            JOIN skins sk ON sk.id = p.skin_id
            LEFT JOIN capes c ON c.id = p.cape_id
            LEFT JOIN refresh_hot h ON h.pid = p.pid
            WHERE %s
            """;

    private final JdbcClient jdbc;

    public PlayerLookupRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Lookup(PlayerRow player, @Nullable HotState hotState) {}

    public Optional<Lookup> findByUsernameIgnoreCase(String username, Instant now) {
        return load("upper(p.username) = upper(:username) ORDER BY p.pid DESC LIMIT 1", "username", username, now);
    }

    public Optional<Lookup> findByUuid(UUID uuid, Instant now) {
        return load("p.uuid = :uuid", "uuid", uuid, now);
    }

    private Optional<Lookup> load(String predicate, String parameter, Object value, Instant now) {
        return this.jdbc.sql(SELECT.formatted(predicate))
                .param(parameter, value)
                .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .query((resultSet, rowNumber) -> {
                    long pid = resultSet.getLong("pid");
                    UUID uuid = resultSet.getObject("uuid", UUID.class);
                    SkinRow skin = new SkinRow(
                            TextureIds.fromBytes(resultSet.getBytes("skin_texture_id")),
                            Skin.Model.valueOf(resultSet.getString("skin_model")),
                            resultSet.getBoolean("skin_legacy"),
                            resultSet.getObject("skin_first_seen", OffsetDateTime.class).toInstant());
                    skin.setId(resultSet.getLong("skin_id"));
                    Long capeId = resultSet.getObject("cape_id", Long.class);
                    CapeRow cape = null;
                    if (capeId != null) {
                        cape = new CapeRow(
                                resultSet.getString("cape_name"),
                                TextureIds.fromBytes(resultSet.getBytes("cape_texture_id")),
                                resultSet.getObject("cape_first_seen", OffsetDateTime.class).toInstant());
                        cape.setId(capeId);
                    }
                    PlayerRow player = new PlayerRow(
                            pid,
                            uuid,
                            resultSet.getString("username"),
                            resultSet.getBoolean("legacy_account"),
                            skin,
                            cape,
                            resultSet.getObject("first_seen", OffsetDateTime.class).toInstant());
                    HotState hotState = null;
                    if (resultSet.getBoolean("viewed_due")) {
                        hotState = new HotState(
                                resultSet.getDouble("change_count"),
                                resultSet.getDouble("observed_days"),
                                resultSet.getObject("last_updated", OffsetDateTime.class).toInstant(),
                                resultSet.getObject("next_refresh_at", OffsetDateTime.class).toInstant(),
                                resultSet.getObject("viewed_until", OffsetDateTime.class).toInstant());
                    }
                    return new Lookup(player, hotState);
                })
                .optional();
    }
}

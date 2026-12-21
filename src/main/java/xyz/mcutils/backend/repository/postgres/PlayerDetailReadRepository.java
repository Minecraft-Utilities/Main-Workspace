package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.common.TextureIds;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Direct-SQL reads for the full player response. The row data and owner counts come back in one query per
 * part of the response, avoiding the entity materialisation and round trips of separate JPA lookups.
 */
@Repository
@Transactional(readOnly = true)
public class PlayerDetailReadRepository {
    private static final String COSMETICS = """
            SELECT 1 AS kind, s.id, s.texture_id, s.model::text AS model, s.legacy, s.first_seen,
                   COALESCE(cr.unique_owners, 0) AS unique_owners, NULL::text AS name
            FROM skins s
            LEFT JOIN cosmetic_read cr ON cr.kind = :skin_kind AND cr.id = s.id
            WHERE s.id = ANY(:skin_ids::bigint[])
            UNION ALL
            SELECT 2, c.id, c.texture_id, NULL::text, false, c.first_seen,
                   COALESCE(cr.unique_owners, 0), c.name
            FROM capes c
            LEFT JOIN cosmetic_read cr ON cr.kind = :cape_kind AND cr.id = c.id
            WHERE c.id = ANY(:cape_ids::bigint[])
            """;
    private static final String PROFILES = """
            SELECT p.pid, p.first_seen, h.last_updated, COALESCE(v.views, 0) AS views,
                   COALESCE(s.uuids, 0) AS submitted, %s AS last_passed
            FROM players p
            LEFT JOIN refresh_hot h ON h.pid = p.pid
            LEFT JOIN player_monthly_views v ON v.pid = p.pid
            LEFT JOIN player_submissions s ON s.pid = p.pid
            WHERE p.pid = ANY(:pids::bigint[])
            """.formatted(RefreshSweepRepository.lastPassedSql("p.pid"));

    private final JdbcClient jdbc;

    public PlayerDetailReadRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Cosmetics(Map<Long, SkinRow> skins, Map<Long, CapeRow> capes,
                            Map<Long, Long> skinOwners, Map<Long, Long> capeOwners) {}

    public record Profile(Instant lastUpdated, long monthlyViews, long submittedUuids) {}

    /**
     * Cosmetic rows and their unique owner counts in two index lookups, one per family.
     */
    public Cosmetics cosmetics(Collection<Long> skinIds, Collection<Long> capeIds) {
        Map<Long, SkinRow> skins = new HashMap<>();
        Map<Long, CapeRow> capes = new HashMap<>();
        Map<Long, Long> skinOwners = new HashMap<>();
        Map<Long, Long> capeOwners = new HashMap<>();
        if (skinIds.isEmpty() && capeIds.isEmpty()) {
            return new Cosmetics(skins, capes, skinOwners, capeOwners);
        }
        long[] skinArray = skinIds.stream().mapToLong(Long::longValue).toArray();
        long[] capeArray = capeIds.stream().mapToLong(Long::longValue).toArray();
        this.jdbc.sql(COSMETICS)
                .param("skin_kind", CosmeticFamily.SKIN.code())
                .param("cape_kind", CosmeticFamily.CAPE.code())
                .param("skin_ids", skinArray)
                .param("cape_ids", capeArray)
                .query((resultSet, rowNumber) -> {
                    long id = resultSet.getLong("id");
                    Instant firstSeen = resultSet.getObject("first_seen", OffsetDateTime.class).toInstant();
                    long owners = resultSet.getLong("unique_owners");
                    if (resultSet.getInt("kind") == 1) {
                        SkinRow skin = new SkinRow(
                                TextureIds.fromBytes(resultSet.getBytes("texture_id")),
                                Skin.Model.valueOf(resultSet.getString("model")),
                                resultSet.getBoolean("legacy"),
                                firstSeen);
                        skin.setId(id);
                        skins.put(id, skin);
                        skinOwners.put(id, owners);
                    } else {
                        CapeRow cape = new CapeRow(
                                resultSet.getString("name"),
                                TextureIds.fromBytes(resultSet.getBytes("texture_id")),
                                firstSeen);
                        cape.setId(id);
                        capes.put(id, cape);
                        capeOwners.put(id, owners);
                    }
                    return null;
                })
                .list();
        return new Cosmetics(skins, capes, skinOwners, capeOwners);
    }

    /**
     * Refresh schedule, monthly views and submission totals of every player in {@code pids}.
     */
    public Map<Long, Profile> profiles(Collection<Long> pids) {
        if (pids.isEmpty()) {
            return Map.of();
        }
        record Row(long pid, Profile profile) {}
        return this.jdbc.sql(PROFILES)
                .param("pids", pids.stream().mapToLong(Long::longValue).toArray())
                .query((resultSet, rowNumber) -> {
                    OffsetDateTime hotLastUpdated = resultSet.getObject("last_updated", OffsetDateTime.class);
                    OffsetDateTime lastPassed = resultSet.getObject("last_passed", OffsetDateTime.class);
                    OffsetDateTime lastUpdated = hotLastUpdated != null ? hotLastUpdated
                            : lastPassed != null ? lastPassed
                            : resultSet.getObject("first_seen", OffsetDateTime.class);
                    return new Row(resultSet.getLong("pid"), new Profile(
                            lastUpdated.toInstant(),
                            resultSet.getLong("views"),
                            resultSet.getLong("submitted")));
                })
                .list().stream()
                .collect(Collectors.toMap(Row::pid, Row::profile));
    }
}

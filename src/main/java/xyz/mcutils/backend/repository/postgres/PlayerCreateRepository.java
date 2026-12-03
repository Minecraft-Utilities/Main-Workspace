package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.model.persistence.postgres.PlayerCapeAdoptionRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerSkinAdoptionRow;

import java.time.Instant;
import java.util.List;

/**
 * Bulk insert of brand-new players. One statement per table: the rows are known to be new, so
 * Hibernate's merge-before-insert existence {@code SELECT} per row would be pure overhead.
 * <p>
 * Callers pass rows sorted by player id so the b-tree inserts of every table walk their indexes in order.
 */
@Repository
public class PlayerCreateRepository {
    private final JdbcClient jdbc;
    private final RefreshHotRepository refreshHotRepository;

    public PlayerCreateRepository(JdbcClient jdbc, RefreshHotRepository refreshHotRepository) {
        this.jdbc = jdbc;
        this.refreshHotRepository = refreshHotRepository;
    }

    /** @return the number of players actually inserted; rows that already existed are skipped. */
    @Transactional
    public int insertAll(List<PlayerRow> players,
                          List<PlayerSkinAdoptionRow> skinAdoptions,
                          List<PlayerCapeAdoptionRow> capeAdoptions,
                          Instant now) {
        List<Long> insertedPids = insertPlayers(players);
        this.refreshHotRepository.insertNew(insertedPids, now);
        insertSkinAdoptions(skinAdoptions);
        insertCapeAdoptions(capeAdoptions);
        return insertedPids.size();
    }

    private List<Long> insertPlayers(List<PlayerRow> rows) {
        int n = rows.size();
        String[] ids = new String[n];
        String[] names = new String[n];
        boolean[] legacy = new boolean[n];
        long[] skinIds = new long[n];
        Long[] capeIds = new Long[n];
        long[] firstSeen = new long[n];
        for (int i = 0; i < n; i++) {
            PlayerRow row = rows.get(i);
            ids[i] = row.getUuid().toString();
            names[i] = row.getUsername();
            legacy[i] = row.isLegacyAccount();
            skinIds[i] = row.getSkin().getId();
            capeIds[i] = row.getCape() != null ? row.getCape().getId() : null;
            firstSeen[i] = row.getFirstSeen().toEpochMilli();
        }
        return this.jdbc.sql("""
                        INSERT INTO players (uuid, username, legacy_account, skin_id, cape_id, first_seen)
                        SELECT v.uuid::uuid, v.username, v.legacy, v.skin_id, v.cape_id, to_timestamp(v.first_seen / 1000.0)
                        FROM unnest(:ids::text[], :names::text[], :legacy::boolean[],
                                    :skins::bigint[], :capes::bigint[], :seen::bigint[])
                             AS v(uuid, username, legacy, skin_id, cape_id, first_seen)
                        ON CONFLICT (uuid) DO NOTHING
                        RETURNING pid
                        """)
                .param("ids", ids)
                .param("names", names)
                .param("legacy", legacy)
                .param("skins", skinIds)
                .param("capes", capeIds)
                .param("seen", firstSeen)
                .query(Long.class)
                .list();
    }

    private void insertSkinAdoptions(List<PlayerSkinAdoptionRow> rows) {
        int n = rows.size();
        String[] players = new String[n];
        long[] skins = new long[n];
        long[] firstSeen = new long[n];
        for (int i = 0; i < n; i++) {
            PlayerSkinAdoptionRow row = rows.get(i);
            players[i] = row.getPlayerId().toString();
            skins[i] = row.getSkinId();
            firstSeen[i] = row.getFirstSeen().toEpochMilli();
        }
        this.jdbc.sql("""
                        INSERT INTO player_skin_adoptions (player_id, skin_id, first_seen, last_equipped_at)
                        SELECT v.player_id::uuid, v.skin_id, to_timestamp(v.first_seen / 1000.0), NULL
                        FROM unnest(:players::text[], :skins::bigint[], :seen::bigint[]) AS v(player_id, skin_id, first_seen)
                        ON CONFLICT (player_id, skin_id) DO NOTHING
                        """)
                .param("players", players)
                .param("skins", skins)
                .param("seen", firstSeen)
                .update();
    }

    private void insertCapeAdoptions(List<PlayerCapeAdoptionRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int n = rows.size();
        String[] players = new String[n];
        long[] capes = new long[n];
        long[] firstSeen = new long[n];
        for (int i = 0; i < n; i++) {
            PlayerCapeAdoptionRow row = rows.get(i);
            players[i] = row.getPlayerId().toString();
            capes[i] = row.getCapeId();
            firstSeen[i] = row.getFirstSeen().toEpochMilli();
        }
        this.jdbc.sql("""
                        INSERT INTO player_cape_adoptions (player_id, cape_id, first_seen, last_equipped_at)
                        SELECT v.player_id::uuid, v.cape_id, to_timestamp(v.first_seen / 1000.0), NULL
                        FROM unnest(:players::text[], :capes::bigint[], :seen::bigint[]) AS v(player_id, cape_id, first_seen)
                        ON CONFLICT (player_id, cape_id) DO NOTHING
                        """)
                .param("players", players)
                .param("capes", capes)
                .param("seen", firstSeen)
                .update();
    }
}

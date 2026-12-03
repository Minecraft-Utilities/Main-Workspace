package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.event.EventOutboxRepository;
import xyz.mcutils.backend.event.EventPayload.CapePayload;
import xyz.mcutils.backend.event.EventPayload.NamePayload;
import xyz.mcutils.backend.event.EventPayload.SkinPayload;
import xyz.mcutils.backend.event.OutboxEvent;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bulk insert of brand-new players. One statement per table: the rows are known to be new, so
 * Hibernate's merge-before-insert existence {@code SELECT} per row would be pure overhead.
 * <p>
 * Callers pass rows sorted by uuid so the b-tree inserts walk their indexes in order.
 */
@Repository
public class PlayerCreateRepository {
    private final JdbcClient jdbc;
    private final RefreshHotRepository refreshHotRepository;
    private final EventOutboxRepository eventOutboxRepository;

    public PlayerCreateRepository(JdbcClient jdbc, RefreshHotRepository refreshHotRepository, EventOutboxRepository eventOutboxRepository) {
        this.jdbc = jdbc;
        this.refreshHotRepository = refreshHotRepository;
        this.eventOutboxRepository = eventOutboxRepository;
    }

    /**
     * Inserts the players that don't exist yet, with their refresh schedule and creation events.
     * A uuid inserted concurrently by another transaction is skipped here, so exactly one caller
     * writes the events for it.
     *
     * @return the number of players actually inserted
     */
    @Transactional
    public int insertAll(List<PlayerRow> players, Instant now) {
        Map<Long, PlayerRow> inserted = insertPlayers(players);
        this.refreshHotRepository.insertNew(List.copyOf(inserted.keySet()), now);
        this.eventOutboxRepository.append(creationEvents(inserted, now));
        return inserted.size();
    }

    private static List<OutboxEvent> creationEvents(Map<Long, PlayerRow> insertedByPid, Instant now) {
        List<OutboxEvent> events = new ArrayList<>(insertedByPid.size() * 3);
        insertedByPid.forEach((pid, player) -> {
            events.add(new OutboxEvent(pid, new SkinPayload(player.getSkin().getId(), null), now));
            if (player.getCape() != null) {
                events.add(new OutboxEvent(pid, new CapePayload(player.getCape().getId(), null), now));
            }
            events.add(new OutboxEvent(pid, new NamePayload(player.getUsername(), true), now));
        });
        return events;
    }

    private Map<Long, PlayerRow> insertPlayers(List<PlayerRow> rows) {
        Map<UUID, PlayerRow> rowsByUuid = new HashMap<>();
        rows.forEach(row -> rowsByUuid.putIfAbsent(row.getUuid(), row));
        int rowCount = rows.size();
        String[] ids = new String[rowCount];
        String[] names = new String[rowCount];
        boolean[] legacy = new boolean[rowCount];
        long[] skinIds = new long[rowCount];
        Long[] capeIds = new Long[rowCount];
        long[] firstSeen = new long[rowCount];
        for (int i = 0; i < rowCount; i++) {
            PlayerRow row = rows.get(i);
            ids[i] = row.getUuid().toString();
            names[i] = row.getUsername();
            legacy[i] = row.isLegacyAccount();
            skinIds[i] = row.getSkin().getId();
            capeIds[i] = row.getCape() != null ? row.getCape().getId() : null;
            firstSeen[i] = row.getFirstSeen().toEpochMilli();
        }
        List<InsertedPlayer> inserted = this.jdbc.sql("""
                        INSERT INTO players (uuid, username, legacy_account, skin_id, cape_id, first_seen)
                        SELECT v.uuid::uuid, v.username, v.legacy, v.skin_id, v.cape_id, to_timestamp(v.first_seen / 1000.0)
                        FROM unnest(:ids::text[], :names::text[], :legacy::boolean[],
                                    :skins::bigint[], :capes::bigint[], :seen::bigint[])
                             AS v(uuid, username, legacy, skin_id, cape_id, first_seen)
                        ON CONFLICT (uuid) DO NOTHING
                        RETURNING pid, uuid
                        """)
                .param("ids", ids)
                .param("names", names)
                .param("legacy", legacy)
                .param("skins", skinIds)
                .param("capes", capeIds)
                .param("seen", firstSeen)
                .query((resultSet, rowNumber) -> new InsertedPlayer(resultSet.getLong("pid"), resultSet.getObject("uuid", UUID.class)))
                .list();
        Map<Long, PlayerRow> insertedByPid = new LinkedHashMap<>();
        inserted.forEach(player -> insertedByPid.put(player.pid(), rowsByUuid.get(player.uuid())));
        return insertedByPid;
    }

    private record InsertedPlayer(long pid, UUID uuid) {}
}

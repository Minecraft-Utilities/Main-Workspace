package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Translates between {@code pid}, the internal key every other table and ClickHouse use, and the
 * UUID and username the API speaks. A page of ranked or event rows needs one primary-key lookup of
 * at most a page of players.
 */
@Repository
public class PlayerIdRepository {
    private final JdbcClient jdbc;

    public PlayerIdRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record PlayerIdentity(long pid, UUID uuid, String username) {}

    /**
     * Resolves players by pid. Pids with no player are absent from the result.
     */
    public Map<Long, PlayerIdentity> findByPids(Collection<Long> pids) {
        if (pids.isEmpty()) {
            return Map.of();
        }
        return this.jdbc.sql("SELECT pid, uuid, username FROM players WHERE pid = ANY(:pids)")
                .param("pids", pids.toArray(Long[]::new))
                .query((resultSet, row) -> new PlayerIdentity(resultSet.getLong("pid"), resultSet.getObject("uuid", UUID.class), resultSet.getString("username")))
                .list().stream()
                .collect(Collectors.toMap(PlayerIdentity::pid, Function.identity()));
    }

    /**
     * Resolves the pid of every tracked UUID. Untracked UUIDs are absent from the result.
     */
    public Map<UUID, Long> findPidsByUuids(Collection<UUID> uuids) {
        if (uuids.isEmpty()) {
            return Map.of();
        }
        List<Map.Entry<UUID, Long>> entries = this.jdbc.sql("SELECT uuid, pid FROM players WHERE uuid = ANY(:uuids)")
                .param("uuids", uuids.toArray(UUID[]::new))
                .query((resultSet, row) -> Map.entry(resultSet.getObject("uuid", UUID.class), resultSet.getLong("pid")))
                .list();
        return entries.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public Optional<Long> findPidByUuid(UUID uuid) {
        return this.jdbc.sql("SELECT pid FROM players WHERE uuid = :uuid")
                .param("uuid", uuid)
                .query(Long.class)
                .optional();
    }
}

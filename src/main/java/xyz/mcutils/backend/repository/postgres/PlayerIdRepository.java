package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Translates between {@code pid}, the internal key every other table and ClickHouse use, and the
 * UUID and username the API speaks. A page of ranked or event rows needs one primary-key lookup of
 * at most a page of players.
 */
public interface PlayerIdRepository extends Repository<PlayerRow, Long> {
    record PlayerIdentity(long pid, UUID uuid, String username) {}

    @Query("SELECT new xyz.mcutils.backend.repository.postgres.PlayerIdRepository$PlayerIdentity(p.pid, p.uuid, p.username) "
            + "FROM PlayerRow p WHERE p.pid IN :pids")
    List<PlayerIdentity> findIdentitiesByPids(@Param("pids") Collection<Long> pids);

    @Query("SELECT new xyz.mcutils.backend.repository.postgres.PlayerIdRepository$PlayerIdentity(p.pid, p.uuid, p.username) "
            + "FROM PlayerRow p WHERE p.uuid IN :uuids")
    List<PlayerIdentity> findIdentitiesByUuids(@Param("uuids") Collection<UUID> uuids);

    /**
     * Resolves players by pid. Pids with no player are absent from the result.
     */
    default Map<Long, PlayerIdentity> findByPids(Collection<Long> pids) {
        if (pids.isEmpty()) {
            return Map.of();
        }
        return findIdentitiesByPids(pids).stream().collect(Collectors.toMap(PlayerIdentity::pid, Function.identity()));
    }

    /**
     * Resolves the pid of every tracked UUID. Untracked UUIDs are absent from the result.
     */
    default Map<UUID, Long> findPidsByUuids(Collection<UUID> uuids) {
        if (uuids.isEmpty()) {
            return Map.of();
        }
        return findIdentitiesByUuids(uuids).stream().collect(Collectors.toMap(PlayerIdentity::uuid, PlayerIdentity::pid));
    }
}

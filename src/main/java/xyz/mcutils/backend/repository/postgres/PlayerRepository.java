package xyz.mcutils.backend.repository.postgres;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;

import java.util.*;

public interface PlayerRepository extends JpaRepository<PlayerRow, Long> {
    /**
     * Usernames are not unique, as a stale name outlives a rename, so the newest player comes first.
     */
    @Query("SELECT p.pid FROM PlayerRow p WHERE UPPER(p.username) = UPPER(:username) ORDER BY p.pid DESC")
    List<Long> findPidsByUsernameIgnoreCase(@Param("username") String username, Limit limit);

    default Optional<Long> findPidByUsernameIgnoreCase(String username) {
        return findPidsByUsernameIgnoreCase(username, Limit.of(1)).stream().findFirst();
    }

    /**
     * Resolves the pid first: a joined username predicate makes the planner pick a parallel plan that costs far
     * more than two index lookups.
     */
    default Optional<PlayerRow> findByUsernameIgnoreCase(String username) {
        return findPidByUsernameIgnoreCase(username).flatMap(this::findById);
    }

    @Override
    @EntityGraph(attributePaths = {"skin", "cape"})
    Optional<PlayerRow> findById(Long pid);

    @EntityGraph(attributePaths = {"skin", "cape"})
    Optional<PlayerRow> findByUuid(UUID uuid);

    /**
     * Case-insensitive prefix search, written as a byte-order range so the {@code text_pattern_ops} index serves it
     * with a bind parameter. {@code chr(1114111)} is the highest code point, so the upper bound sits past every
     * username that starts with the prefix.
     */
    @Query(value = """
            SELECT * FROM players
            WHERE upper(username) ~>=~ upper(:prefix) AND upper(username) ~<~ (upper(:prefix) || chr(1114111))
            ORDER BY upper(username) USING ~<~
            LIMIT :limit
            """, nativeQuery = true)
    List<PlayerRow> searchByUsernamePrefix(@Param("prefix") String prefix, @Param("limit") int limit);

    @Override
    @EntityGraph(attributePaths = {"skin", "cape"})
    List<PlayerRow> findAllById(Iterable<Long> pids);

    @Query("SELECT p.username FROM PlayerRow p WHERE p.skin.id = :skinId")
    List<String> findUsernamesBySkinId(long skinId, Pageable pageable);

    @Query("SELECT p.username FROM PlayerRow p WHERE p.cape.id = :capeId")
    List<String> findUsernamesByCapeId(long capeId, Pageable pageable);

    @Query("SELECT p.uuid FROM PlayerRow p WHERE p.uuid IN :uuids")
    Set<UUID> findExistingUuids(@Param("uuids") Collection<UUID> uuids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PlayerRow p WHERE p.uuid = :uuid")
    Optional<PlayerRow> findByUuidForUpdate(@Param("uuid") UUID uuid);

    @Query("SELECT p.skin FROM PlayerRow p WHERE p.uuid = :uuid")
    Optional<SkinRow> findSkinByUuid(@Param("uuid") UUID uuid);

    @Query("SELECT p.skin FROM PlayerRow p WHERE UPPER(p.username) = UPPER(:username)")
    Optional<SkinRow> findSkinByUsernameIgnoreCase(@Param("username") String username);

    @Query("SELECT p.cape FROM PlayerRow p WHERE UPPER(p.username) = UPPER(:username) AND p.cape IS NOT NULL")
    Optional<CapeRow> findCapeByUsernameIgnoreCase(@Param("username") String username);
}

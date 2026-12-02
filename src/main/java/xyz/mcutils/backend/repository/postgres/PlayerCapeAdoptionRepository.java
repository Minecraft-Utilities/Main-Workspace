package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry;
import xyz.mcutils.backend.model.persistence.postgres.PlayerCapeAdoptionId;
import xyz.mcutils.backend.model.persistence.postgres.PlayerCapeAdoptionRow;

import java.util.List;
import java.util.UUID;

public interface PlayerCapeAdoptionRepository extends JpaRepository<PlayerCapeAdoptionRow, PlayerCapeAdoptionId> {
    @Query("""
            SELECT a FROM PlayerCapeAdoptionRow a
            JOIN FETCH a.cape
            WHERE a.playerId = :playerId
            ORDER BY a.firstSeen ASC
            """)
    List<PlayerCapeAdoptionRow> findByPlayerIdOrderByFirstSeenAsc(@Param("playerId") UUID playerId);

    /**
     * Counts a cape's owners whose uppercased username matches {@code pattern}, a LIKE pattern
     * escaped with {@code !}. Uppercase so the {@code upper(username) text_pattern_ops} index serves prefixes.
     */
    @Query("""
            SELECT COUNT(a) FROM PlayerCapeAdoptionRow a, PlayerRow p
            WHERE a.capeId = :capeId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            """)
    long countOwners(@Param("capeId") long capeId, @Param("pattern") String pattern);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerCapeAdoptionRow a, PlayerRow p
            WHERE a.capeId = :capeId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY a.firstSeen DESC, a.playerId ASC
            """)
    List<CapeOwnerEntry> findOwnersNewest(@Param("capeId") long capeId, @Param("pattern") String pattern, Pageable pageable);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerCapeAdoptionRow a, PlayerRow p
            WHERE a.capeId = :capeId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY a.firstSeen ASC, a.playerId ASC
            """)
    List<CapeOwnerEntry> findOwnersOldest(@Param("capeId") long capeId, @Param("pattern") String pattern, Pageable pageable);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerCapeAdoptionRow a, PlayerRow p
            WHERE a.capeId = :capeId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY p.username ASC, a.playerId ASC
            """)
    List<CapeOwnerEntry> findOwnersByUsername(@Param("capeId") long capeId, @Param("pattern") String pattern, Pageable pageable);
}

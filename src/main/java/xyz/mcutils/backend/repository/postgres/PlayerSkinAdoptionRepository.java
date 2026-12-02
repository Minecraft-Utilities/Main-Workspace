package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry;
import xyz.mcutils.backend.model.persistence.postgres.PlayerSkinAdoptionId;
import xyz.mcutils.backend.model.persistence.postgres.PlayerSkinAdoptionRow;

import java.util.List;
import java.util.UUID;

public interface PlayerSkinAdoptionRepository extends JpaRepository<PlayerSkinAdoptionRow, PlayerSkinAdoptionId> {
    /**
     * JOIN FETCH mirrors {@link PlayerCapeAdoptionRepository}; without it, every
     * {@code adoption.getSkin()} call issued a separate lazy SELECT (N+1 on player
     * profile/search responses).
     */
    @Query("""
            SELECT a FROM PlayerSkinAdoptionRow a
            JOIN FETCH a.skin
            WHERE a.playerId = :playerId
            ORDER BY a.firstSeen ASC
            """)
    List<PlayerSkinAdoptionRow> findByPlayerIdOrderByFirstSeenAsc(@Param("playerId") UUID playerId);

    /**
     * Counts a skin's owners whose uppercased username matches {@code pattern}, a LIKE pattern
     * esskind with {@code !}. Uppercase so the {@code upper(username) text_pattern_ops} index serves prefixes.
     */
    @Query("""
            SELECT COUNT(a) FROM PlayerSkinAdoptionRow a, PlayerRow p
            WHERE a.skinId = :skinId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            """)
    long countOwners(@Param("skinId") long skinId, @Param("pattern") String pattern);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerSkinAdoptionRow a, PlayerRow p
            WHERE a.skinId = :skinId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY a.firstSeen DESC, a.playerId ASC
            """)
    List<SkinOwnerEntry> findOwnersNewest(@Param("skinId") long skinId, @Param("pattern") String pattern, Pageable pageable);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerSkinAdoptionRow a, PlayerRow p
            WHERE a.skinId = :skinId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY a.firstSeen ASC, a.playerId ASC
            """)
    List<SkinOwnerEntry> findOwnersOldest(@Param("skinId") long skinId, @Param("pattern") String pattern, Pageable pageable);

    @Query("""
            SELECT new xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry(p.id, p.username, a.firstSeen)
            FROM PlayerSkinAdoptionRow a, PlayerRow p
            WHERE a.skinId = :skinId AND p.id = a.playerId AND UPPER(p.username) LIKE :pattern ESCAPE '!'
            ORDER BY p.username ASC, a.playerId ASC
            """)
    List<SkinOwnerEntry> findOwnersByUsername(@Param("skinId") long skinId, @Param("pattern") String pattern, Pageable pageable);
}

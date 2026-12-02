package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;

import java.util.Optional;
import java.util.List;
import java.util.Collection;

public interface SkinRepository extends JpaRepository<SkinRow, Long> {
    Optional<SkinRow> findByTextureId(String textureId);

    List<SkinRow> findByTextureIdIn(Collection<String> textureIds);

    @Modifying
    @Transactional
    @Query("UPDATE SkinRow s SET s.legacy = :legacy WHERE s.textureId IN :textureIds AND s.legacy IS DISTINCT FROM :legacy")
    int updateLegacyByTextureIds(@Param("textureIds") Collection<String> textureIds, @Param("legacy") boolean legacy);
}

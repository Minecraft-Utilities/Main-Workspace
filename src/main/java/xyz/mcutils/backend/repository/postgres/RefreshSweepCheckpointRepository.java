package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import xyz.mcutils.backend.model.persistence.postgres.RefreshSweepCheckpointRow;

import java.time.Instant;
import java.util.Optional;

public interface RefreshSweepCheckpointRepository extends JpaRepository<RefreshSweepCheckpointRow, Instant> {
    @Query("SELECT max(c.checkedAt) FROM RefreshSweepCheckpointRow c WHERE c.pass = :pass")
    Optional<Instant> findLatestCheckpointOfPass(@Param("pass") int pass);
}

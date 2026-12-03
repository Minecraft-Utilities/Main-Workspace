package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.RefreshHotRow;

import java.time.Instant;
import java.util.Optional;

public interface RefreshHotRowRepository extends JpaRepository<RefreshHotRow, Long> {
    Optional<RefreshHotRow> findByPidAndViewedUntilAfterAndNextRefreshAtBefore(long pid, Instant viewedAfter, Instant dueBefore);
}

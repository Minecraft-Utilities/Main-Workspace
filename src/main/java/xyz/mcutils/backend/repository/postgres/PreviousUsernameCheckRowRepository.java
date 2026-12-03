package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.PreviousUsernameCheckRow;

import java.time.Instant;
import java.util.List;

public interface PreviousUsernameCheckRowRepository extends JpaRepository<PreviousUsernameCheckRow, String> {
    List<PreviousUsernameCheckRow> findByDueAtLessThanEqualOrderByDueAt(Instant dueBy, Limit limit);

    long countByDueAtLessThanEqual(Instant dueBy);
}

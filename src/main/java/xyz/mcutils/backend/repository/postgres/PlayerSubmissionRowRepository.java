package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.PlayerSubmissionRow;

public interface PlayerSubmissionRowRepository extends JpaRepository<PlayerSubmissionRow, Long> {
}

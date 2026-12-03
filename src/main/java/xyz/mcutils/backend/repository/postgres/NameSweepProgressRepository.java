package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.NameSweepProgressRow;

public interface NameSweepProgressRepository extends JpaRepository<NameSweepProgressRow, Short> {
}

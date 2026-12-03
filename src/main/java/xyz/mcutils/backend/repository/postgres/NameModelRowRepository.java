package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.NameModelRow;

public interface NameModelRowRepository extends JpaRepository<NameModelRow, Short> {
}

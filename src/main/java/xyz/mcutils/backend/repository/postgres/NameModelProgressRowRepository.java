package xyz.mcutils.backend.repository.postgres;

import org.springframework.data.jpa.repository.JpaRepository;
import xyz.mcutils.backend.model.persistence.postgres.NameModelProgressRow;

public interface NameModelProgressRowRepository extends JpaRepository<NameModelProgressRow, Short> {
}

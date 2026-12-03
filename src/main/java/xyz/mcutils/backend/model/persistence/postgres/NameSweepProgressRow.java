package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "name_sweep_progress")
@Getter
@NoArgsConstructor
public class NameSweepProgressRow {
    @Id
    private short length;

    @Column(nullable = false)
    private long nextIndex;

    @Column(nullable = false)
    private int passes;
}

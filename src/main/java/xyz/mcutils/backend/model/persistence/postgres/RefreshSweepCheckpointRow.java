package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "refresh_sweep_checkpoints")
@Getter
@NoArgsConstructor
public class RefreshSweepCheckpointRow {
    @Id
    @Column(name = "at")
    private Instant checkedAt;

    @Column(nullable = false)
    private int pass;

    @Column(nullable = false)
    private long cursorPid;
}

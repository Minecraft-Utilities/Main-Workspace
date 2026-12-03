package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;

@Entity
@Table(name = "refresh_hot")
@Getter
@NoArgsConstructor
public class RefreshHotRow {
    @Id
    private long pid;

    @Column(nullable = false)
    private double changeCount;

    @Column(nullable = false)
    private double observedDays;

    @Column(nullable = false)
    private Instant lastUpdated;

    @Column(nullable = false)
    private Instant nextRefreshAt;

    @Nullable
    private Instant viewedUntil;
}

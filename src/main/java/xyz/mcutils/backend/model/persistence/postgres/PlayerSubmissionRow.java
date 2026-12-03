package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "player_submissions")
@Getter
@NoArgsConstructor
public class PlayerSubmissionRow {
    @Id
    private long pid;

    @Column(nullable = false)
    private long uuids;
}

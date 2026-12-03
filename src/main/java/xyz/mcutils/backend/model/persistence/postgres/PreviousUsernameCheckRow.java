package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "previous_username_checks")
@Getter
@NoArgsConstructor
public class PreviousUsernameCheckRow {
    @Id
    private String username;

    @Column(nullable = false)
    private Instant dueAt;

    @Column(nullable = false)
    private short attempts;
}

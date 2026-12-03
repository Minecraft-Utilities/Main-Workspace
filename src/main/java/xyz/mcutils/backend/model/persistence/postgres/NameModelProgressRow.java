package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.Nullable;

@Entity
@Table(name = "name_model_progress")
@Getter
@NoArgsConstructor
public class NameModelProgressRow {
    @Id
    private short length;

    @Column(nullable = false)
    private int cost;

    @Nullable
    private String lastName;

    @Column(nullable = false)
    private long consumed;

    @Column(nullable = false)
    private int passes;
}

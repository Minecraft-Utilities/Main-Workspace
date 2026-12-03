package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "name_model")
@Getter
@NoArgsConstructor
public class NameModelRow {
    @Id
    private short id;

    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] model;

    @Column(nullable = false)
    private long trainedOn;
}

package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "capes")
@Getter
@Setter
@NoArgsConstructor
public class CapeRow {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(unique = true)
    private String name;

    @Convert(converter = TextureIdConverter.class)
    @Column(nullable = false, unique = true, columnDefinition = "bytea")
    private String textureId;

    @Column(nullable = false, name = "first_seen")
    private Instant firstSeen;

    public CapeRow(String name, String textureId, Instant firstSeen) {
        this.name = name;
        this.textureId = textureId;
        this.firstSeen = firstSeen;
    }
}

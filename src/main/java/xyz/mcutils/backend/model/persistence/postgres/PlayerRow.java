package xyz.mcutils.backend.model.persistence.postgres;

import jakarta.persistence.*;
import lombok.*;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "players")
@Getter
@Setter
@NoArgsConstructor
public class PlayerRow {
    /**
     * Internal key that every other table references. It never leaves the backend; the API speaks {@link #uuid}.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private long pid;

    @Column(nullable = false, unique = true, updatable = false)
    private UUID uuid;

    @Column(nullable = false)
    private String username;

    @Column(nullable = false)
    private boolean legacyAccount;

    @ManyToOne
    @JoinColumn(nullable = false, name = "skin_id")
    private SkinRow skin;

    @ManyToOne
    @JoinColumn(name = "cape_id")
    @Nullable
    private CapeRow cape;

    @Column(nullable = false)
    private Instant firstSeen;

    public PlayerRow(UUID uuid, String username, boolean legacyAccount, SkinRow skin, @Nullable CapeRow cape, Instant firstSeen) {
        this(0, uuid, username, legacyAccount, skin, cape, firstSeen);
    }

    public PlayerRow(long pid, UUID uuid, String username, boolean legacyAccount, SkinRow skin, @Nullable CapeRow cape, Instant firstSeen) {
        this.pid = pid;
        this.uuid = uuid;
        this.username = username;
        this.legacyAccount = legacyAccount;
        this.skin = skin;
        this.cape = cape;
        this.firstSeen = firstSeen;
    }
}

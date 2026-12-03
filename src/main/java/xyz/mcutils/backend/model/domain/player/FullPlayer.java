package xyz.mcutils.backend.model.domain.player;

import lombok.*;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.model.domain.skin.Skin;

import java.time.Instant;
import java.util.Set;

@SuperBuilder
@NoArgsConstructor
@Getter
@Setter
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class FullPlayer extends BasicPlayer {
    /**
     * Is this profile legacy?
     * <p>
     * A "Legacy" profile is a profile that
     * has not yet migrated to a Mojang account.
     * </p>
     */
    private boolean legacyAccount;

    /**
     * The amount of new uuids this player has submitted.
     */
    private long submittedUuids;

    private long monthlyViews;
    private Set<Skin> skinHistory;
    @Nullable
    private Set<VanillaCape> capeHistory;
    @Nullable
    private Set<UsernameHistory> usernameHistory;
    private Instant lastUpdated;
}

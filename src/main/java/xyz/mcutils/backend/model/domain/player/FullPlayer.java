package xyz.mcutils.backend.model.domain.player;

import lombok.*;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.service.PlayerService;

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

    public static FullPlayer fromRow(PlayerRow playerRow, PlayerService playerService) {
        CapeRow cape = playerRow.getCape();
        PlayerRefreshRepository.PlayerStats stats = playerService.getPlayerStats(playerRow.getUuid());
        return FullPlayer.builder()
                .uniqueId(playerRow.getUuid())
                .username(playerRow.getUsername())
                .skin(Skin.fromRowForPlayer(playerRow.getSkin(), playerRow.getUuid()))
                .cape(cape != null ? VanillaCape.fromRowForPlayer(cape, playerRow.getUuid()) : null)
                .firstSeen(playerRow.getFirstSeen())
                .legacyAccount(playerRow.isLegacyAccount())
                .submittedUuids(playerService.getSubmittedUuids(playerRow))
                .monthlyViews(stats.monthlyViews())
                .skinHistory(playerService.getSkinHistory(playerRow))
                .capeHistory(playerService.getCapeHistory(playerRow))
                .usernameHistory(playerService.getUsernameHistory(playerRow))
                .lastUpdated(stats.lastUpdated())
                .build();
    }
}

package xyz.mcutils.backend.model.domain.player;

import lombok.*;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import xyz.mcutils.backend.common.PlayerUtils;
import xyz.mcutils.backend.model.domain.cape.impl.VanillaCape;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;

import java.time.Instant;
import java.util.UUID;

@SuperBuilder
@NoArgsConstructor
@Getter
@Setter
@EqualsAndHashCode
@ToString
public class BasicPlayer {
    /**
     * The UUID of the player.
     */
    @Id
    private UUID uniqueId;

    /**
     * The username of the player.
     */
    private String username;

    /**
     * The Skin for the player.
     */
    private Skin skin;

    /**
     * The Cape for the player.
     */
    @Nullable
    private VanillaCape cape;

    /**
     * The date this player was first seen on.
     */
    private Instant firstSeen;

    /**
     * The hex colour of this player's dot on the in-game locator bar.
     */
    public String getLocatorBarColor() {
        return PlayerUtils.getLocatorBarColor(uniqueId);
    }

    public static BasicPlayer fromRow(PlayerRow row, PlayerOwnerCounts ownerTotals) {
        CapeRow cape = row.getCape();
        return BasicPlayer.builder()
                .uniqueId(row.getUuid())
                .username(row.getUsername())
                .skin(Skin.fromRowForPlayer(row.getSkin(), row.getUuid(), ownerTotals.skin(row.getSkin().getId())))
                .cape(cape != null ? VanillaCape.fromRowForPlayer(cape, row.getUuid(), ownerTotals.cape(cape.getId())) : null)
                .firstSeen(row.getFirstSeen())
                .build();
    }

    public static BasicPlayer from(FullPlayer full) {
        return BasicPlayer.builder()
                .uniqueId(full.getUniqueId())
                .username(full.getUsername())
                .skin(full.getSkin())
                .cape(full.getCape())
                .firstSeen(full.getFirstSeen())
                .build();
    }
}

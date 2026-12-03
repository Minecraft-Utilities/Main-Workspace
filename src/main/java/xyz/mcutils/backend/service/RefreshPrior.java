package xyz.mcutils.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * How much more or less often than average a player is expected to change, from the two signals that
 * predict it before any history exists: owning a cape and wearing a popular skin.
 */
@Service
public class RefreshPrior {
    /**
     * A cape owner changes about 4.27 times as often as a player without one.
     */
    static final double CAPE_MULTIPLIER = 4.27;
    static final double NO_CAPE_MULTIPLIER = 1.0;
    /**
     * Wearing a popular skin lowers the change rate: those players are settled on a common skin.
     */
    static final double POPULAR_SKIN_MULTIPLIER = 0.15;
    static final double UNPOPULAR_SKIN_MULTIPLIER = 0.95;

    private final PopularSkins popularSkins;
    private final double meanMultiplier;

    /**
     * @param meanMultiplier mean of the raw multiplier over all players; dividing by it keeps the average
     *                       player's prior at the base rate. Measured, not derived from the two shares, because
     *                       capes and popular skins are anti-correlated.
     */
    public RefreshPrior(PopularSkins popularSkins,
                        @Value("${mc-utils.player-refresh.prior.mean-multiplier:1.05}") double meanMultiplier) {
        this.popularSkins = popularSkins;
        this.meanMultiplier = meanMultiplier;
    }

    /**
     * @return 1.0 for the average player, above it for cape owners and below it for popular-skin wearers
     */
    public double multiplier(long skinId, boolean hasCape) {
        double raw = (hasCape ? CAPE_MULTIPLIER : NO_CAPE_MULTIPLIER)
                * (this.popularSkins.contains(skinId) ? POPULAR_SKIN_MULTIPLIER : UNPOPULAR_SKIN_MULTIPLIER);
        return raw / this.meanMultiplier;
    }
}

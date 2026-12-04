package xyz.mcutils.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.repository.redis.RankingRepository;

import java.util.Set;

/**
 * The ids of skins worn by many players, used as a prior on how often a player changes. Kept in memory
 * because it is consulted for every refreshed player, and reloaded by a job since the counts only move slowly.
 */
@Service
@Slf4j
public class PopularSkins {
    private final RankingRepository rankingRepository;
    private final long minimumUniqueOwners;
    private volatile Set<Long> skinIds = Set.of();

    public PopularSkins(
            RankingRepository rankingRepository,
            @Value("${mc-utils.player-refresh.popular-skins.min-unique-owners:10000}") long minimumUniqueOwners
    ) {
        this.rankingRepository = rankingRepository;
        this.minimumUniqueOwners = minimumUniqueOwners;
    }

    public boolean contains(long skinId) {
        return this.skinIds.contains(skinId);
    }

    /**
     * Replaces the set from the Redis skin ranking. When Redis cannot answer, the previous set stays, so the prior
     * degrades to slightly stale rather than to none.
     */
    public void reload() {
        try {
            this.skinIds = Set.copyOf(this.rankingRepository.skinIdsWithAtLeastOwners(this.minimumUniqueOwners));
        } catch (RuntimeException exception) {
            log.warn("Keeping {} popular skins, reload failed: {}", this.skinIds.size(), exception.toString());
        }
    }
}

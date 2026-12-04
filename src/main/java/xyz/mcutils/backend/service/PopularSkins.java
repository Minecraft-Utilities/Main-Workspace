package xyz.mcutils.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.repository.clickhouse.SkinRankingRepository;

import java.util.Set;

/**
 * The ids of skins worn by many players, used as a prior on how often a player changes. Kept in memory
 * because it is consulted for every refreshed player, and reloaded by a job since the counts only move slowly.
 */
@Service
@Slf4j
public class PopularSkins {
    private final SkinRankingRepository skinRankingRepository;
    private final long minimumUniqueOwners;
    private volatile Set<Long> skinIds = Set.of();

    public PopularSkins(
            SkinRankingRepository skinRankingRepository,
            @Value("${mc-utils.player-refresh.popular-skins.min-unique-owners:10000}") long minimumUniqueOwners
    ) {
        this.skinRankingRepository = skinRankingRepository;
        this.minimumUniqueOwners = minimumUniqueOwners;
    }

    public boolean contains(long skinId) {
        return this.skinIds.contains(skinId);
    }

    /**
     * Replaces the set from ClickHouse. When ClickHouse cannot answer, the previous set stays, so the prior
     * degrades to slightly stale rather than to none.
     */
    public void reload() {
        try {
            this.skinIds = Set.copyOf(this.skinRankingRepository.skinIdsWithUniqueOwners(this.minimumUniqueOwners));
        } catch (RuntimeException exception) {
            log.warn("Keeping {} popular skins, reload failed: {}", this.skinIds.size(), exception.toString());
        }
    }
}

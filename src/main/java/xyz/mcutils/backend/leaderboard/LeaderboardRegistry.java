package xyz.mcutils.backend.leaderboard;

import xyz.mcutils.backend.exception.impl.BadRequestException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves a leaderboard by its API key. The registry is generic over the entity id type so each
 * domain registers its own set of leaderboards without sharing a bean.
 */
public final class LeaderboardRegistry<I> {
    private final Map<String, Leaderboard<I>> leaderboards;

    /**
     * @param leaderboards accepts a subtype list so a domain can register through its own marker
     *                     interface instead of widening every entry to a plain generic argument
     */
    public LeaderboardRegistry(List<? extends Leaderboard<I>> leaderboards) {
        Map<String, Leaderboard<I>> byKey = new LinkedHashMap<>();
        for (Leaderboard<I> leaderboard : leaderboards) {
            if (byKey.putIfAbsent(leaderboard.key(), leaderboard) != null) {
                throw new IllegalStateException("Duplicate leaderboard key '%s'".formatted(leaderboard.key()));
            }
        }
        this.leaderboards = Collections.unmodifiableMap(byKey);
    }

    /**
     * Resolves the API value to its leaderboard.
     *
     * @throws BadRequestException when no leaderboard uses {@code key}
     */
    public Leaderboard<I> get(String key) {
        Leaderboard<I> leaderboard = this.leaderboards.get(key);
        if (leaderboard == null) {
            throw new BadRequestException("Invalid or unknown leaderboard '%s'".formatted(key));
        }
        return leaderboard;
    }

    public Set<String> keys() {
        return this.leaderboards.keySet();
    }
}

package xyz.mcutils.backend.leaderboard.impl.player;

import xyz.mcutils.backend.leaderboard.Leaderboard;

/**
 * Marks a leaderboard whose ranked entities are players, identified by pid.
 *
 * <p>Spring resolves injected leaderboard lists by generic argument, but {@code Leaderboard<Long>}
 * alone cannot tell the player domain from the skin domain, which is also ranked by a long id.
 * Without this marker both domains' leaderboards would be injected into the same registry, so each
 * domain declares its own marker and injects that type instead.
 */
public interface PlayerLeaderboard extends Leaderboard<Long> {
    int PLAYERS_PER_PAGE = 20;
    int MAX_PAGES = 50;
    int MAX_ENTRIES = PLAYERS_PER_PAGE * MAX_PAGES;
}

package xyz.mcutils.backend.model.domain.player;

/**
 * One row of a player leaderboard.
 *
 * @param rank   1-based position across the whole leaderboard, not just the page
 * @param value  the statistic the leaderboard is sorted by
 */
public record PlayerLeaderboardEntry(int rank, BasicPlayer player, long value) {}

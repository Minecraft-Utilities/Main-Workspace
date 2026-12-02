package xyz.mcutils.backend.leaderboard.impl.player;

import xyz.mcutils.backend.model.domain.player.BasicPlayer;

/**
 * One row of a ranked player list.
 *
 * @param rank  1-based position across the whole leaderboard, not just the page
 * @param value the statistic the list is ranked by
 */
public record PlayerListEntry(int rank, BasicPlayer player, long value) {}

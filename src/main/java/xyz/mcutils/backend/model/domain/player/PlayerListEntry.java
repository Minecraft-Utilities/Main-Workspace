package xyz.mcutils.backend.model.domain.player;

/**
 * One row of the players list.
 *
 * @param rank   1-based position across the whole list, not just the page
 * @param value  the statistic the players list is sorted by
 */
public record PlayerListEntry(int rank, BasicPlayer player, long value) {}

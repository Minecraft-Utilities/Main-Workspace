package xyz.mcutils.backend.leaderboard.impl.cape;

import xyz.mcutils.backend.leaderboard.Leaderboard;

/**
 * Marks a leaderboard whose ranked entities are capes.
 *
 * <p>{@code Leaderboard<Long>} alone cannot tell the cape domain from any other domain ranked by a
 * long id, so the cape beans declare this marker and the registry injects it instead of the bare
 * generic type.
 */
public interface CapeLeaderboard extends Leaderboard<Long> {}

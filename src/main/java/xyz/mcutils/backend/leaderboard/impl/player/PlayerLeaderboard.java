package xyz.mcutils.backend.leaderboard.impl.player;

import xyz.mcutils.backend.leaderboard.Leaderboard;

import java.util.UUID;

/**
 * Marks a leaderboard whose ranked entities are players.
 *
 * <p>Spring resolves injected leaderboard lists by generic argument, but {@code Leaderboard<UUID>}
 * alone cannot tell the player domain from any other domain ranked by UUID. Without this marker a
 * player bean and a leaderboard of another entity type sharing {@code UUID} would both be injected
 * into the same registry, so each domain declares its own marker and injects that type instead.
 */
public interface PlayerLeaderboard extends Leaderboard<UUID> {}

package xyz.mcutils.backend.leaderboard.impl.skin;

import xyz.mcutils.backend.leaderboard.Leaderboard;

/**
 * Marks a leaderboard whose ranked entities are skins.
 *
 * <p>Spring resolves injected leaderboard lists by generic argument, but {@code Leaderboard<Long>}
 * alone cannot tell the skin domain from any other domain ranked by a long id. Without this marker
 * a skin bean and a leaderboard of another entity type sharing {@code Long} would both be injected
 * into the same registry, so each domain declares its own marker and injects that type instead.
 */
public interface SkinLeaderboard extends Leaderboard<Long> {}

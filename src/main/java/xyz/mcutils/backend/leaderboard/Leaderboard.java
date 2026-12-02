package xyz.mcutils.backend.leaderboard;

import java.util.List;

/**
 * A leaderboard over one statistic, ranked over entities of type {@code I}. Each implementation
 * owns its query, so a new leaderboard is added by registering a bean and needs no change in the
 * code that serves it.
 */
public interface Leaderboard<I> {

    /**
     * The stable API value that selects this leaderboard, for example {@code MONTHLY_VIEWS}.
     */
    String key();

    /**
     * Gets one page of ranked entities, highest value first with the entity id as the tie-break.
     */
    List<Ranked<I>> page(int limit, int offset);

    /**
     * Counts ranked entities, stopping at {@code cap} so a deep list never costs a full scan.
     */
    long count(int cap);

    /**
     * Gets the entity's value in this leaderboard, or 0 when the entity is not ranked. This is how
     * callers outside the leaderboard read the same statistic.
     */
    long valueOf(I id);

    /**
     * A ranked entity id and the value it is ranked by.
     */
    record Ranked<I>(I id, long value) {}
}

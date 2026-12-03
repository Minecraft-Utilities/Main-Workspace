package xyz.mcutils.backend.model.domain.player;

import java.util.Map;

/**
 * The unique owner counts of every skin and cape on one response, fetched in bulk so embedding them
 * costs a query per cosmetic family rather than one per entry. An id missing from a map has no owners.
 */
public record PlayerOwnerCounts(Map<Long, Long> skins, Map<Long, Long> capes) {
    public long skin(long skinId) {
        return this.skins.getOrDefault(skinId, 0L);
    }

    public long cape(long capeId) {
        return this.capes.getOrDefault(capeId, 0L);
    }
}

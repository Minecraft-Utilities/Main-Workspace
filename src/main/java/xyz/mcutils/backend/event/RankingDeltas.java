package xyz.mcutils.backend.event;

import xyz.mcutils.backend.event.RelayBatchBuilder.FirstRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.RelayRows;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What one relay batch adds to each Redis ranking, derived from the same rows that go to ClickHouse so a
 * replayed batch yields identical deltas.
 *
 * @param skins       one entry per skin that gained owners
 * @param capes       one entry per cape that gained owners
 * @param nameChanges one entry per player with new name changes
 * @param latestSkins the skins first seen in the batch
 */
public record RankingDeltas(List<SkinDelta> skins, List<CountDelta> capes, List<CountDelta> nameChanges, List<LatestSkin> latestSkins) {

    /**
     * @param firstSighting the skin had no owner before the batch, so {@code newOwners} is its whole
     *                      owner count
     */
    public record SkinDelta(long id, long newOwners, boolean firstSighting) {
    }

    public record CountDelta(long id, long amount) {
    }

    public record LatestSkin(long id, long firstSeenEpochMillis) {
    }

    /**
     * A skin's first sighting is the owner row with ordinal 1, which the builder only hands out when
     * ClickHouse held no owner of the skin before the batch, so the flag is exact.
     */
    public static RankingDeltas from(RelayRows rows) {
        Set<Long> firstSeen = new HashSet<>();
        for (FirstRow first : rows.skins().firsts()) {
            firstSeen.add(first.id());
        }
        List<SkinDelta> skins = rows.skins().totals().stream()
                .filter((totals) -> totals.uniqueOwners() > 0)
                .map((totals) -> new SkinDelta(totals.id(), totals.uniqueOwners(), firstSeen.contains(totals.id())))
                .toList();
        List<CountDelta> capes = rows.capes().totals().stream()
                .filter((totals) -> totals.uniqueOwners() > 0)
                .map((totals) -> new CountDelta(totals.id(), totals.uniqueOwners()))
                .toList();
        List<CountDelta> nameChanges = rows.nameChanges().stream()
                .map((change) -> new CountDelta(change.pid(), change.changes()))
                .toList();
        List<LatestSkin> latestSkins = rows.skins().firsts().stream()
                .map((first) -> new LatestSkin(first.id(), first.at().toEpochMilli()))
                .toList();
        return new RankingDeltas(skins, capes, nameChanges, latestSkins);
    }
}

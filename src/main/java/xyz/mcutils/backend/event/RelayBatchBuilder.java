package xyz.mcutils.backend.event;

import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.OwnerPair;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Computes every derived ClickHouse row of one relay batch from its events and the owner state that
 * was already stored before the batch. It does no I/O, so a retry that reads the same state
 * produces exactly the same rows.
 *
 * <p>A (cosmetic, player) pair is new when it is not in {@link OwnerLookup#existingPairs()} and the
 * event is the pair's first in this batch. New pairs take the ordinals after the cosmetic's stored
 * maximum, in event-id order. Every delta is collapsed per key, and tables without rows come back
 * as empty lists.
 */
public final class RelayBatchBuilder {
    private static final long SECONDS_PER_MINUTE = 60;

    private RelayBatchBuilder() {
    }

    /**
     * @param events ordered by id, which is what makes ordinal assignment deterministic
     */
    public static RelayRows build(long batch, List<StoredEvent> events, OwnerLookup skinLookup, OwnerLookup capeLookup) {
        CosmeticAccumulator skins = new CosmeticAccumulator(batch, skinLookup);
        CosmeticAccumulator capes = new CosmeticAccumulator(batch, capeLookup);
        StatsAccumulator stats = new StatsAccumulator();
        List<EquipRow> equips = new ArrayList<>();
        Map<Long, Long> nameChanges = new TreeMap<>();

        for (StoredEvent event : events) {
            switch (event.payload()) {
                case EventPayload.SkinPayload skin -> {
                    equips.add(new EquipRow(skin.skinId(), event.pid(), event.at()));
                    if (skins.apply(event, skin.skinId(), skin.previousSkinId())) {
                        stats.add(event.at(), 0, 1, 0, 0);
                    }
                }
                case EventPayload.CapePayload cape -> {
                    if (capes.apply(event, cape.capeId(), cape.previousCapeId())) {
                        stats.add(event.at(), 0, 0, 1, 0);
                    }
                }
                case EventPayload.NamePayload name -> {
                    if (name.initial()) {
                        stats.add(event.at(), 1, 0, 0, 0);
                    } else {
                        nameChanges.merge(event.pid(), 1L, Long::sum);
                        stats.add(event.at(), 0, 0, 0, 1);
                    }
                }
            }
        }

        List<NameChangeRow> nameChangeRows = new ArrayList<>();
        nameChanges.forEach((pid, changes) -> nameChangeRows.add(new NameChangeRow(pid, changes)));
        return new RelayRows(skins.toRows(), capes.toRows(), equips, nameChangeRows, stats.minuteRows(), stats.totalRows());
    }

    /**
     * The owner state stored before the batch: pairs that already exist, and the highest ordinal of
     * each cosmetic that has any.
     */
    public record OwnerLookup(Set<OwnerPair> existingPairs, Map<Long, Long> highestOrdinals) {
        public static final OwnerLookup EMPTY = new OwnerLookup(Set.of(), Map.of());
    }

    public record OwnerRow(long id, long ordinal, long pid, Instant at, long batch) {
    }

    /**
     * The highest ordinal a cosmetic had after the batch, written only for cosmetics that gained owners.
     */
    public record HeadRow(long id, long batch, long ordinal) {
    }

    public record FirstRow(long id, long pid, Instant at) {
    }

    public record TotalsRow(long id, long uniqueOwners, long currentOwners) {
    }

    public record EquipRow(long skinId, long pid, Instant at) {
    }

    public record NameChangeRow(long pid, long changes) {
    }

    public record MinuteRow(long minuteEpochSeconds, long players, long skins, long capes, long nameChanges) {
    }

    public record StatsTotalsRow(long players, long skins, long capes, long nameChanges) {
    }

    public record CosmeticRows(List<OwnerRow> owners, List<HeadRow> heads, List<FirstRow> firsts, List<TotalsRow> totals) {
    }

    /**
     * @param statsTotals holds at most one row, kept as a list so an empty batch is an empty table
     *                    like every other
     */
    public record RelayRows(
            CosmeticRows skins,
            CosmeticRows capes,
            List<EquipRow> equips,
            List<NameChangeRow> nameChanges,
            List<MinuteRow> minutes,
            List<StatsTotalsRow> statsTotals
    ) {
    }

    private static final class CosmeticAccumulator {
        private final long batch;
        private final OwnerLookup lookup;
        private final Set<OwnerPair> seen = new HashSet<>();
        private final Map<Long, Long> lastOrdinals = new TreeMap<>();
        private final List<OwnerRow> owners = new ArrayList<>();
        private final List<FirstRow> firsts = new ArrayList<>();
        // id -> {unique owners delta, current owners delta}, sorted so the rows are deterministic
        private final Map<Long, long[]> totals = new TreeMap<>();

        CosmeticAccumulator(long batch, OwnerLookup lookup) {
            this.batch = batch;
            this.lookup = lookup;
        }

        /**
         * @return true if the event made its player the first owner of the cosmetic
         */
        boolean apply(StoredEvent event, Long id, Long previousId) {
            boolean first = false;
            if (previousId != null) {
                this.totals.computeIfAbsent(previousId, key -> new long[2])[1]--;
            }
            if (id != null) {
                long[] delta = this.totals.computeIfAbsent(id, key -> new long[2]);
                delta[1]++;
                OwnerPair pair = new OwnerPair(id, event.pid());
                if (!this.lookup.existingPairs().contains(pair) && this.seen.add(pair)) {
                    long ordinal = this.lastOrdinals.merge(id, this.lookup.highestOrdinals().getOrDefault(id, 0L) + 1, (previous, initial) -> previous + 1);
                    this.owners.add(new OwnerRow(id, ordinal, event.pid(), event.at(), this.batch));
                    delta[0]++;
                    if (ordinal == 1) {
                        this.firsts.add(new FirstRow(id, event.pid(), event.at()));
                        first = true;
                    }
                }
            }
            return first;
        }

        CosmeticRows toRows() {
            List<TotalsRow> rows = new ArrayList<>();
            this.totals.forEach((id, delta) -> {
                if (delta[0] != 0 || delta[1] != 0) {
                    rows.add(new TotalsRow(id, delta[0], delta[1]));
                }
            });
            List<HeadRow> heads = new ArrayList<>();
            this.lastOrdinals.forEach((id, ordinal) -> heads.add(new HeadRow(id, this.batch, ordinal)));
            return new CosmeticRows(this.owners, heads, this.firsts, rows);
        }
    }

    private static final class StatsAccumulator {
        private final Map<Long, long[]> minutes = new TreeMap<>();
        private final long[] totals = new long[4];

        void add(Instant at, long players, long skins, long capes, long nameChanges) {
            long minute = Math.floorDiv(at.getEpochSecond(), SECONDS_PER_MINUTE) * SECONDS_PER_MINUTE;
            long[] deltas = {players, skins, capes, nameChanges};
            long[] bucket = this.minutes.computeIfAbsent(minute, key -> new long[4]);
            for (int i = 0; i < deltas.length; i++) {
                bucket[i] += deltas[i];
                this.totals[i] += deltas[i];
            }
        }

        List<MinuteRow> minuteRows() {
            List<MinuteRow> rows = new ArrayList<>();
            this.minutes.forEach((minute, bucket) -> rows.add(new MinuteRow(minute, bucket[0], bucket[1], bucket[2], bucket[3])));
            return rows;
        }

        List<StatsTotalsRow> totalRows() {
            if (this.totals[0] == 0 && this.totals[1] == 0 && this.totals[2] == 0 && this.totals[3] == 0) {
                return List.of();
            }
            return List.of(new StatsTotalsRow(this.totals[0], this.totals[1], this.totals[2], this.totals[3]));
        }
    }
}

package xyz.mcutils.backend.event;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.RelayBatchBuilder.CosmeticRows;
import xyz.mcutils.backend.event.RelayBatchBuilder.EquipRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.FirstRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.HeadRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.MinuteRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.NameChangeRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerLookup;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.RelayRows;
import xyz.mcutils.backend.event.RelayBatchBuilder.StatsTotalsRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.TotalsRow;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.OwnerPair;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelayBatchBuilderTest {
    private static final Instant MINUTE_ONE = Instant.parse("2026-01-01T00:00:10Z");
    private static final Instant MINUTE_ONE_LATER = Instant.parse("2026-01-01T00:00:50Z");
    private static final Instant MINUTE_TWO = Instant.parse("2026-01-01T00:01:05Z");
    private static final long BATCH = 7;

    @Test
    void ordinalsContinueFromTheStoredMaximum() {
        OwnerLookup stored = new OwnerLookup(Set.of(new OwnerPair(5, 1), new OwnerPair(5, 2)), Map.of(5L, 2L));

        RelayRows rows = build(List.of(skin(10, 3, 5, null, MINUTE_ONE), skin(11, 4, 5, null, MINUTE_ONE)), stored, OwnerLookup.EMPTY);

        assertEquals(List.of(new OwnerRow(5, 3, 3, MINUTE_ONE, BATCH), new OwnerRow(5, 4, 4, MINUTE_ONE, BATCH)), rows.skins().owners());
        assertEquals(List.of(new HeadRow(5, BATCH, 4)), rows.skins().heads());
        assertTrue(rows.skins().firsts().isEmpty());
        assertEquals(List.of(new TotalsRow(5, 2, 2)), rows.skins().totals());
        assertTrue(rows.statsTotals().isEmpty());
        assertTrue(rows.minutes().isEmpty());
    }

    @Test
    void duplicatePairInOneBatchGetsOneOrdinal() {
        RelayRows rows = build(List.of(
                skin(10, 1, 5, null, MINUTE_ONE),
                skin(11, 1, 6, 5L, MINUTE_ONE),
                skin(12, 1, 5, 6L, MINUTE_ONE)), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        assertEquals(List.of(
                new OwnerRow(5, 1, 1, MINUTE_ONE, BATCH),
                new OwnerRow(6, 1, 1, MINUTE_ONE, BATCH)), rows.skins().owners());
        assertEquals(List.of(new HeadRow(5, BATCH, 1), new HeadRow(6, BATCH, 1)), rows.skins().heads());
        assertEquals(List.of(new FirstRow(5, 1, MINUTE_ONE), new FirstRow(6, 1, MINUTE_ONE)), rows.skins().firsts());
        assertEquals(List.of(new TotalsRow(5, 1, 1), new TotalsRow(6, 1, 0)), rows.skins().totals());
    }

    @Test
    void pairExistingFromAnEarlierBatchIsNotNewAgain() {
        OwnerLookup stored = new OwnerLookup(Set.of(new OwnerPair(5, 1)), Map.of(5L, 1L));

        RelayRows rows = build(List.of(skin(10, 1, 5, 6L, MINUTE_ONE)), stored, OwnerLookup.EMPTY);

        assertTrue(rows.skins().owners().isEmpty());
        assertTrue(rows.skins().heads().isEmpty());
        assertTrue(rows.skins().firsts().isEmpty());
        assertEquals(List.of(new TotalsRow(5, 0, 1), new TotalsRow(6, 0, -1)), rows.skins().totals());
        assertEquals(List.of(new EquipRow(5, 1, MINUTE_ONE)), rows.equips());
    }

    @Test
    void reEquippingAPreviousSkinMovesCurrentOwnersOnly() {
        OwnerLookup stored = new OwnerLookup(Set.of(new OwnerPair(5, 1), new OwnerPair(6, 1)), Map.of(5L, 1L, 6L, 1L));

        RelayRows rows = build(List.of(skin(10, 1, 5, 6L, MINUTE_ONE)), stored, OwnerLookup.EMPTY);

        assertTrue(rows.skins().owners().isEmpty());
        assertEquals(List.of(new TotalsRow(5, 0, 1), new TotalsRow(6, 0, -1)), rows.skins().totals());
        assertTrue(rows.statsTotals().isEmpty());
    }

    @Test
    void capeRemovalOnlyDecrementsThePreviousCape() {
        RelayRows rows = build(List.of(cape(10, 1, null, 9L, MINUTE_ONE)), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        assertTrue(rows.capes().owners().isEmpty());
        assertTrue(rows.capes().firsts().isEmpty());
        assertEquals(List.of(new TotalsRow(9, 0, -1)), rows.capes().totals());
        assertTrue(rows.statsTotals().isEmpty());
    }

    @Test
    void capeAddedForTheFirstTimeIsOrdinalOne() {
        RelayRows rows = build(List.of(cape(10, 1, 9L, null, MINUTE_ONE)), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        assertEquals(List.of(new OwnerRow(9, 1, 1, MINUTE_ONE, BATCH)), rows.capes().owners());
        assertEquals(List.of(new FirstRow(9, 1, MINUTE_ONE)), rows.capes().firsts());
        assertEquals(List.of(new TotalsRow(9, 1, 1)), rows.capes().totals());
        assertEquals(List.of(new StatsTotalsRow(0, 0, 1, 0)), rows.statsTotals());
        assertTrue(rows.skins().owners().isEmpty());
        assertTrue(rows.equips().isEmpty());
    }

    @Test
    void firstTwoOwnersOfANewSkinInOneBatchGiveOneFirstAndOneStatsIncrement() {
        RelayRows rows = build(List.of(skin(10, 1, 5, null, MINUTE_ONE), skin(11, 2, 5, null, MINUTE_ONE_LATER)), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        assertEquals(List.of(new OwnerRow(5, 1, 1, MINUTE_ONE, BATCH), new OwnerRow(5, 2, 2, MINUTE_ONE_LATER, BATCH)), rows.skins().owners());
        assertEquals(List.of(new FirstRow(5, 1, MINUTE_ONE)), rows.skins().firsts());
        assertEquals(List.of(new TotalsRow(5, 2, 2)), rows.skins().totals());
        assertEquals(List.of(new StatsTotalsRow(0, 1, 0, 0)), rows.statsTotals());
        assertEquals(List.of(new MinuteRow(minute(MINUTE_ONE), 0, 1, 0, 0)), rows.minutes());
        assertEquals(2, rows.equips().size());
    }

    @Test
    void initialNamesCountPlayersAndLaterNamesCountChanges() {
        RelayRows rows = build(List.of(
                name(10, 1, "Alpha", true, MINUTE_ONE),
                name(11, 2, "Beta", true, MINUTE_TWO),
                name(12, 1, "Gamma", false, MINUTE_TWO),
                name(13, 1, "Delta", false, MINUTE_TWO)), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        assertEquals(List.of(new NameChangeRow(1, 2)), rows.nameChanges());
        assertEquals(List.of(new StatsTotalsRow(2, 0, 0, 2)), rows.statsTotals());
        assertEquals(List.of(
                new MinuteRow(minute(MINUTE_ONE), 1, 0, 0, 0),
                new MinuteRow(minute(MINUTE_TWO), 1, 0, 0, 2)), rows.minutes());
        assertTrue(rows.skins().owners().isEmpty());
        assertTrue(rows.skins().totals().isEmpty());
    }

    @Test
    void emptyBatchProducesNoRows() {
        RelayRows rows = build(List.of(), OwnerLookup.EMPTY, OwnerLookup.EMPTY);

        for (CosmeticRows cosmetics : List.of(rows.skins(), rows.capes())) {
            assertTrue(cosmetics.owners().isEmpty());
            assertTrue(cosmetics.heads().isEmpty());
            assertTrue(cosmetics.firsts().isEmpty());
            assertTrue(cosmetics.totals().isEmpty());
        }
        assertTrue(rows.equips().isEmpty());
        assertTrue(rows.nameChanges().isEmpty());
        assertTrue(rows.minutes().isEmpty());
        assertTrue(rows.statsTotals().isEmpty());
    }

    private static RelayRows build(List<StoredEvent> events, OwnerLookup skins, OwnerLookup capes) {
        return RelayBatchBuilder.build(BATCH, events, skins, capes);
    }

    private static long minute(Instant at) {
        return at.getEpochSecond() / 60 * 60;
    }

    private static StoredEvent skin(long id, long pid, long skinId, Long previousSkinId, Instant at) {
        return new StoredEvent(id, pid, new EventPayload.SkinPayload(skinId, previousSkinId), at);
    }

    private static StoredEvent cape(long id, long pid, Long capeId, Long previousCapeId, Instant at) {
        return new StoredEvent(id, pid, new EventPayload.CapePayload(capeId, previousCapeId), at);
    }

    private static StoredEvent name(long id, long pid, String name, boolean initial, Instant at) {
        return new StoredEvent(id, pid, new EventPayload.NamePayload(name, initial), at);
    }
}

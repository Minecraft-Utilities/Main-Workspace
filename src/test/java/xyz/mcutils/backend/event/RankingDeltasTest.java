package xyz.mcutils.backend.event;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.RankingDeltas.CountDelta;
import xyz.mcutils.backend.event.RankingDeltas.LatestSkin;
import xyz.mcutils.backend.event.RankingDeltas.SkinDelta;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerLookup;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.OwnerPair;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingDeltasTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:10.250Z");

    @Test
    void firstSightingIsOnlyFlaggedForSkinsWithoutStoredOwners() {
        OwnerLookup stored = new OwnerLookup(Set.of(new OwnerPair(5, 1)), Map.of(5L, 1L));
        List<StoredEvent> events = List.of(
                event(1, 1, new EventPayload.SkinPayload(7, null)),
                event(2, 2, new EventPayload.SkinPayload(7, null)),
                event(3, 3, new EventPayload.SkinPayload(5, null)),
                event(4, 1, new EventPayload.SkinPayload(5, null)));

        RankingDeltas deltas = RankingDeltas.from(RelayBatchBuilder.build(9, events, stored, OwnerLookup.EMPTY));

        assertEquals(List.of(new SkinDelta(5, 1, false), new SkinDelta(7, 2, true)), deltas.skins());
        assertEquals(List.of(new LatestSkin(7, AT.toEpochMilli())), deltas.latestSkins());
    }

    @Test
    void releasedOnlyCosmeticsAndRepeatedEquipsAddNothing() {
        OwnerLookup stored = new OwnerLookup(Set.of(new OwnerPair(5, 1), new OwnerPair(6, 1)), Map.of(5L, 1L, 6L, 1L));
        List<StoredEvent> events = List.of(
                event(1, 1, new EventPayload.SkinPayload(5, 6L)),
                event(2, 1, new EventPayload.CapePayload(null, 20L)));

        RankingDeltas deltas = RankingDeltas.from(RelayBatchBuilder.build(9, events, stored, OwnerLookup.EMPTY));

        assertEquals(List.of(), deltas.skins());
        assertEquals(List.of(), deltas.capes());
        assertEquals(List.of(), deltas.latestSkins());
    }

    @Test
    void capesAndNameChangesCarryTheirCounts() {
        List<StoredEvent> events = List.of(
                event(1, 1, new EventPayload.CapePayload(20L, null)),
                event(2, 2, new EventPayload.CapePayload(20L, null)),
                event(3, 2, new EventPayload.NamePayload("a", true)),
                event(4, 2, new EventPayload.NamePayload("b", false)),
                event(5, 2, new EventPayload.NamePayload("c", false)));

        RankingDeltas deltas = RankingDeltas.from(RelayBatchBuilder.build(9, events, OwnerLookup.EMPTY, OwnerLookup.EMPTY));

        assertEquals(List.of(new CountDelta(20, 2)), deltas.capes());
        assertEquals(List.of(new CountDelta(2, 2)), deltas.nameChanges());
    }

    private static StoredEvent event(long id, long pid, EventPayload payload) {
        return new StoredEvent(id, pid, payload, AT);
    }
}

package xyz.mcutils.backend.common;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;
import xyz.mcutils.backend.event.EventPayload.CapePayload;
import xyz.mcutils.backend.event.EventPayload.SkinPayload;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.event.OutboxEvent;
import xyz.mcutils.backend.exception.impl.BadRequestException;
import xyz.mcutils.backend.model.domain.cape.CapeOwnerEntry;
import xyz.mcutils.backend.model.domain.skin.SkinOwnerEntry;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository;
import xyz.mcutils.backend.repository.postgres.JpaRepositories;
import xyz.mcutils.backend.repository.postgres.PlayerIdRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Owner pages in both directions at several depths, with players resolved from Postgres.
 */
@Testcontainers
class OwnerPagesTest {
    private static final int OWNERS = 60;
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private static EventStoreFixture fixture;

    private OwnerPages ownerPages;
    private long skinId;
    private long capeId;
    private List<Long> pids;

    @BeforeAll
    static void startStores() {
        fixture = EventStoreFixture.get();
    }

    @BeforeEach
    void seed() {
        fixture.reset();
        this.skinId = fixture.insertSkin("01");
        this.capeId = fixture.insertCape("02");
        this.pids = new ArrayList<>();
        List<OutboxEvent> events = new ArrayList<>();
        for (int i = 0; i < OWNERS; i++) {
            long pid = fixture.insertPlayer("Owner" + i, this.skinId);
            this.pids.add(pid);
            Instant at = START.plusSeconds(i);
            events.add(new OutboxEvent(pid, new SkinPayload(this.skinId, null), at));
            if (i % 2 == 0) {
                events.add(new OutboxEvent(pid, new CapePayload(this.capeId, null), at));
            }
        }
        fixture.publish(events);
        this.ownerPages = new OwnerPages(new OwnerRepository(fixture.client()),
                JpaRepositories.of(fixture.dataSource()).get(PlayerIdRepository.class));
    }

    @Test
    void oldestFirstListsOwnersInDiscoveryOrderWithTheirUuidAndUsername() {
        Pagination.Page<SkinOwnerEntry> page = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 1, "oldest", SkinOwnerEntry::new);

        assertEquals(OWNERS, page.getTotalItems());
        assertEquals(3, page.getTotalPages());
        assertEquals(24, page.getItems().size());
        assertEquals("Owner0", page.getItems().getFirst().username());
        assertEquals(START, page.getItems().getFirst().firstSeen());
        assertEquals(uuidOf(this.pids.getFirst()), page.getItems().getFirst().uuid());
        assertEquals("Owner23", page.getItems().getLast().username());
    }

    @Test
    void newestFirstCountsDownFromTheLastOwner() {
        Pagination.Page<SkinOwnerEntry> page = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 1, "newest", SkinOwnerEntry::new);

        assertEquals("Owner59", page.getItems().getFirst().username());
        assertEquals(START.plusSeconds(59), page.getItems().getFirst().firstSeen());
        assertEquals("Owner36", page.getItems().getLast().username());
    }

    @Test
    void theLastPageIsShortInBothDirections() {
        Pagination.Page<SkinOwnerEntry> newest = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 3, "newest", SkinOwnerEntry::new);
        Pagination.Page<SkinOwnerEntry> oldest = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 3, "oldest", SkinOwnerEntry::new);

        assertEquals(List.of("Owner11", "Owner10", "Owner9", "Owner8", "Owner7", "Owner6", "Owner5", "Owner4", "Owner3", "Owner2", "Owner1", "Owner0"),
                newest.getItems().stream().map(SkinOwnerEntry::username).toList());
        assertEquals(12, oldest.getItems().size());
        assertEquals("Owner48", oldest.getItems().getFirst().username());
        assertEquals("Owner59", oldest.getItems().getLast().username());
    }

    @Test
    void capeOwnersOnlyIncludeThePlayersThatHadTheCape() {
        Pagination.Page<CapeOwnerEntry> page = this.ownerPages.page(CosmeticFamily.CAPE, this.capeId, 1, "newest", CapeOwnerEntry::new);

        assertEquals(OWNERS / 2, page.getTotalItems());
        assertEquals("Owner58", page.getItems().getFirst().username());
        assertEquals("Owner12", page.getItems().getLast().username());
        assertTrue(page.getItems().stream().allMatch((entry) -> Integer.parseInt(entry.username().substring(5)) % 2 == 0));
    }

    @Test
    void anUnknownSortIsRejected() {
        assertThrows(BadRequestException.class, () -> this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 1, "sideways", SkinOwnerEntry::new));
    }

    @Test
    void aCosmeticNobodyOwnsHasAnEmptyPage() {
        Pagination.Page<SkinOwnerEntry> page = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId + 99, 1, "newest", SkinOwnerEntry::new);

        assertEquals(0, page.getTotalItems());
        assertTrue(page.getItems().isEmpty());
    }

    @Test
    void ownersWhoseAccountIsGoneAreLeftOut() {
        fixture.jdbc().update("DELETE FROM players WHERE pid = ?", this.pids.getFirst());

        Pagination.Page<SkinOwnerEntry> page = this.ownerPages.page(CosmeticFamily.SKIN, this.skinId, 1, "oldest", SkinOwnerEntry::new);

        assertEquals(23, page.getItems().size());
        assertEquals("Owner1", page.getItems().getFirst().username());
    }

    private static UUID uuidOf(long pid) {
        return JpaRepositories.of(fixture.dataSource()).get(PlayerIdRepository.class).findByPids(List.of(pid)).get(pid).uuid();
    }
}

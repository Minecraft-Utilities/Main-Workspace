package xyz.mcutils.backend.repository.redis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.model.domain.player.history.RecentUsernameChange;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RecentNameChangeRepositoryTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final RecentNameChangeRepository REPOSITORY = new RecentNameChangeRepository(FIXTURE.redis(), JsonMapper.builder().build());

    @BeforeEach
    void emptyRedis() {
        FIXTURE.flushRedis();
    }

    @Test
    void aChangeRoundTripsWithEveryField() {
        RecentUsernameChange change = new RecentUsernameChange(UUID.randomUUID(), "NewName", "OldName", Instant.parse("2026-12-03T10:15:30.123Z"));

        REPOSITORY.push(change);

        assertEquals(List.of(change), REPOSITORY.getRecent());
    }

    @Test
    void theNewestChangeComesFirst() {
        RecentUsernameChange first = change(1);
        RecentUsernameChange second = change(2);
        RecentUsernameChange third = change(3);

        REPOSITORY.push(first);
        REPOSITORY.push(second);
        REPOSITORY.push(third);

        assertEquals(List.of(third, second, first), REPOSITORY.getRecent());
    }

    @Test
    void onlyTheNewestFiftyAreKept() {
        for (int i = 0; i < RecentNameChangeRepository.LIMIT + 10; i++) {
            REPOSITORY.push(change(i));
        }

        List<RecentUsernameChange> recent = REPOSITORY.getRecent();

        assertEquals(RecentNameChangeRepository.LIMIT, recent.size());
        assertEquals(change(RecentNameChangeRepository.LIMIT + 9).newUsername(), recent.getFirst().newUsername());
        assertEquals(change(10).newUsername(), recent.getLast().newUsername());
        assertEquals((long) RecentNameChangeRepository.LIMIT, FIXTURE.redis().opsForList().size(RecentNameChangeRepository.KEY));
    }

    private static RecentUsernameChange change(int index) {
        return new RecentUsernameChange(new UUID(0, index), "new" + index, "old" + index, Instant.ofEpochSecond(1_000_000 + index));
    }
}

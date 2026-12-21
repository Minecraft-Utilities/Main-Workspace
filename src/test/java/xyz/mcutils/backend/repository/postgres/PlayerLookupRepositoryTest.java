package xyz.mcutils.backend.repository.postgres;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.HotState;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerLookupRepositoryTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private PlayerLookupRepository lookup;
    private UUID playerUuid;
    private long pid;

    @BeforeAll
    static void start() {
        EventStoreFixture.get();
    }

    @BeforeEach
    void seed() {
        FIXTURE.reset();
        long skinId = FIXTURE.insertSkin("ab");
        long capeId = FIXTURE.insertCape("cd");
        this.playerUuid = UUID.randomUUID();
        this.pid = FIXTURE.jdbc().queryForObject("""
                INSERT INTO players (uuid, username, legacy_account, skin_id, cape_id, first_seen)
                VALUES (?, 'LookupPlayer', false, ?, ?, ?) RETURNING pid
                """, Long.class, this.playerUuid, skinId, capeId, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
        this.lookup = new PlayerLookupRepository(JdbcClient.create(FIXTURE.dataSource()));
    }

    @Test
    void findsPlayerByUsernameOrUuidAndReportsDueHotStateInTheSameQuery() {
        FIXTURE.jdbc().update("""
                INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until)
                VALUES (?, 2.5, 3.5, ?, ?, ?)
                """, this.pid, OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(NOW.minusSeconds(30), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(NOW.plusSeconds(300), ZoneOffset.UTC));

        PlayerLookupRepository.Lookup byName = this.lookup.findByUsernameIgnoreCase("lookupplayer", NOW).orElseThrow();
        PlayerLookupRepository.Lookup byUuid = this.lookup.findByUuid(this.playerUuid, NOW).orElseThrow();

        for (PlayerLookupRepository.Lookup result : java.util.List.of(byName, byUuid)) {
            assertEquals(this.pid, result.player().getPid());
            assertEquals("LookupPlayer", result.player().getUsername());
            assertEquals("ab".repeat(32), result.player().getSkin().getTextureId());
            assertEquals("cd".repeat(32), result.player().getCape().getTextureId());
            HotState hot = result.hotState();
            assertEquals(2.5, hot.changeCount());
            assertEquals(3.5, hot.observedDays());
            assertEquals(NOW.minusSeconds(60), hot.lastUpdated());
            assertEquals(NOW.minusSeconds(30), hot.nextRefreshAt());
            assertEquals(NOW.plusSeconds(300), hot.viewedUntil());
        }
    }

    @Test
    void hotStateIsAbsentWhenThePlayerIsNotViewedOrNotDue() {
        assertNull(this.lookup.findByUuid(this.playerUuid, NOW).orElseThrow().hotState());
        FIXTURE.jdbc().update("""
                INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until)
                VALUES (?, 1, 1, ?, ?, ?)
                """, this.pid, OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(NOW.plusSeconds(600), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(NOW.plusSeconds(300), ZoneOffset.UTC));

        assertNull(this.lookup.findByUuid(this.playerUuid, NOW).orElseThrow().hotState());
        assertTrue(this.lookup.findByUsernameIgnoreCase("missing", NOW).isEmpty());
    }
}

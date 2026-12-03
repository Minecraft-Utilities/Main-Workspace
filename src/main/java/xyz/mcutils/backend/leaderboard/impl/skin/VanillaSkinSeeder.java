package xyz.mcutils.backend.leaderboard.impl.skin;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandSettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.model.domain.skin.VanillaSkinTextureIds;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.SkinRepository;

import java.util.List;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/**
 * Copies the ids of the vanilla skins into ClickHouse so the trending ranking can exclude them.
 *
 * <p>Skins get their id when they are first stored in Postgres, so a vanilla skin that has not been
 * seen yet is picked up on the next start. the insert skips ids already present, so every start can
 * submit the full set.
 */
@Component
@Slf4j
public class VanillaSkinSeeder {
    private final SkinRepository skinRepository;
    private final Client client;
    private final long timeoutMillis;

    public VanillaSkinSeeder(
            SkinRepository skinRepository,
            Client client,
            @Value("${mc-utils.clickhouse.long-query-timeout-ms}") long timeoutMillis
    ) {
        this.skinRepository = skinRepository;
        this.client = client;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Failures are logged rather than thrown: this runs on application start, and an unreachable
     * ClickHouse must not keep the whole backend from booting.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        try {
            List<SkinRow> skins = this.skinRepository.findByTextureIdIn(VanillaSkinTextureIds.ALL);
            if (skins.isEmpty()) {
                return;
            }
            List<Long> ids = skins.stream().map(SkinRow::getId).toList();
            this.client.execute(
                    "INSERT INTO vanilla_skins (id) SELECT arrayJoin({ids:Array(UInt64)}) AS id "
                            + "WHERE id NOT IN (SELECT id FROM vanilla_skins)",
                    Map.of("ids", ids),
                    commandSettings()
            ).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while seeding vanilla skins", exception);
        } catch (ExecutionException | RuntimeException exception) {
            log.error("Failed to seed vanilla skins; the trending ranking will include them until the next start", exception);
        }
    }

    private CommandSettings commandSettings() {
        CommandSettings settings = new CommandSettings();
        settings.setNetworkTimeout(this.timeoutMillis, ChronoUnit.MILLIS);
        return settings;
    }
}

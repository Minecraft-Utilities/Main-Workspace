package xyz.mcutils.backend.leaderboard.impl.skin;

import com.clickhouse.client.api.Client;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.model.domain.skin.VanillaSkinTextureIds;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.SkinRepository;

import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.ExecutionException;

/**
 * Copies the ids of the vanilla skins into ClickHouse so the trending ranking can exclude them.
 *
 * <p>Skins get their id when they are first stored in Postgres, so a vanilla skin that has not been
 * seen yet is picked up on the next start. {@code vanilla_skins} deduplicates ids, so every start
 * can insert the full set.
 */
@Component
public class VanillaSkinSeeder {
    private final SkinRepository skinRepository;
    private final Client client;

    public VanillaSkinSeeder(SkinRepository skinRepository, Client client) {
        this.skinRepository = skinRepository;
        this.client = client;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        List<SkinRow> skins = this.skinRepository.findByTextureIdIn(VanillaSkinTextureIds.ALL);
        if (skins.isEmpty()) {
            return;
        }
        StringJoiner values = new StringJoiner(",");
        for (SkinRow skin : skins) {
            values.add("(" + skin.getId() + ")");
        }
        try {
            this.client.execute("INSERT INTO vanilla_skins (id) VALUES " + values).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while seeding vanilla skins", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Failed to seed vanilla skins", exception);
        }
    }
}

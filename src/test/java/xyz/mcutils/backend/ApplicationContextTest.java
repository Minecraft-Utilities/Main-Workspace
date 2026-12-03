package xyz.mcutils.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import xyz.mcutils.backend.controller.PlayerController;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.job.JobRunner;
import xyz.mcutils.backend.service.MetricService;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Boots the whole application against real Postgres and ClickHouse containers. Wiring mistakes such as an
 * ambiguous bean only surface when the full context starts, which no slice test does.
 * <p>
 * Redis is never contacted while the context starts, and the job runner is replaced so no background job
 * reaches the outside world. The metric service is replaced too: its metrics live in JVM-wide static
 * registries, so a second instance fails whenever another test in the same JVM has already built one.
 */
@SpringBootTest(classes = Main.class)
class ApplicationContextTest {
    @MockitoBean
    private JobRunner jobRunner;

    @MockitoBean
    private MetricService metricService;

    @Autowired
    private PlayerController playerController;

    @DynamicPropertySource
    static void stores(DynamicPropertyRegistry registry) {
        EventStoreFixture fixture = EventStoreFixture.get();
        registry.add("spring.datasource.url", () -> fixture.dataSource().getUrl());
        registry.add("spring.datasource.username", () -> fixture.dataSource().getUser());
        registry.add("spring.datasource.password", () -> fixture.dataSource().getPassword());
        registry.add("mc-utils.clickhouse.url", fixture::clickhouseUrl);
        registry.add("mc-utils.player-views.ip-salt", () -> "context-test-salt");
    }

    @Test
    void theFullContextStartsAndWiresTheControllers() {
        assertNotNull(this.playerController);
    }
}

package xyz.mcutils.backend.service;

import xyz.mcutils.backend.metric.impl.player.PlayerChangesDetectedMetric;
import xyz.mcutils.backend.repository.postgres.PreviousUsernameCheckRepository;

import static org.mockito.Mockito.mock;

/**
 * The metrics live in static state and a second {@link MetricService} would fail on the duplicate registrations,
 * so every test that needs them goes through here.
 */
final class MetricServiceTestSupport {
    private MetricServiceTestSupport() {
    }

    static synchronized void registerMetrics() {
        if (MetricService.getMetric(PlayerChangesDetectedMetric.class) != null) {
            return;
        }
        new MetricService(
                mock(PlayerSubmitService.class),
                mock(PlayerService.class),
                mock(MojangService.class),
                mock(StatisticsService.class),
                mock(PreviousUsernameCheckRepository.class)
        );
    }
}

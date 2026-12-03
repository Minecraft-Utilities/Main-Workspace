package xyz.mcutils.backend.metric.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Cadence shared by the jobs that push metrics. Each job is switched off with its own
 * {@code mc-utils.jobs.<name>.enabled} setting.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "mc-utils.metrics")
public class MetricsProperties {
    private Duration refreshInterval = Duration.ofMinutes(1);
}

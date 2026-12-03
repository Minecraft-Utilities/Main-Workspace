package xyz.mcutils.backend.metric.vm;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import xyz.mcutils.backend.metric.config.MetricsProperties;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsProperties;

/**
 * Registers the VictoriaMetrics connection and metrics push properties with Spring.
 */
@Configuration
@EnableConfigurationProperties({VictoriaMetricsProperties.class, MetricsProperties.class})
public class VictoriaMetricsConfig {
}

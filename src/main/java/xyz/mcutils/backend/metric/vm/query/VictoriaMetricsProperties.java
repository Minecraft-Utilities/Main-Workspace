package xyz.mcutils.backend.metric.vm.query;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Connection and timeout settings for the VictoriaMetrics instance metrics are written to and read from.
 * Its retention must cover the longest window that is queried, which is 30 days for the Mojang status.
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "mc-utils.victoria-metrics")
public class VictoriaMetricsProperties {
    @NotBlank
    private String url = "http://localhost:8428";

    private Duration connectTimeout = Duration.ofSeconds(5);

    private Duration queryTimeout = Duration.ofSeconds(30);

    private Duration writeTimeout = Duration.ofSeconds(30);

    public String getImportUrl() {
        return endpoint("/api/v1/import/prometheus");
    }

    public String getQueryUrl() {
        return endpoint("/api/v1/query");
    }

    public String getQueryRangeUrl() {
        return endpoint("/api/v1/query_range");
    }

    private String endpoint(String path) {
        return (this.url.endsWith("/") ? this.url.substring(0, this.url.length() - 1) : this.url) + path;
    }
}

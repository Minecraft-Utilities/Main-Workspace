package xyz.mcutils.backend.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One {@link AdaptiveRateLimiter} per upstream host, so every outbound request to a host shares
 * one budget that shrinks when that host pushes back, regardless of which caller made the request.
 */
@Component
public class HostRateLimiters {
    private final Map<String, Double> configuredCeilings;
    private final double defaultCeiling;
    private final Map<String, AdaptiveRateLimiter> limiters = new ConcurrentHashMap<>();

    public HostRateLimiters(
            Environment environment,
            @Value("${mc-utils.http-client.default-rate-limit:20}") double defaultCeiling
    ) {
        this.configuredCeilings = Binder.get(environment)
                .bind("mc-utils.http-client.rate-limits", Bindable.mapOf(String.class, Double.class))
                .orElse(Map.of());
        this.defaultCeiling = defaultCeiling;
    }

    public AdaptiveRateLimiter forUrl(String url) {
        String host = URI.create(url).getHost();
        String key = host == null ? "unknown" : host.toLowerCase(Locale.ROOT);
        return this.limiters.computeIfAbsent(key, hostName ->
                new AdaptiveRateLimiter("http-" + hostName, this.configuredCeilings.getOrDefault(hostName, this.defaultCeiling)));
    }
}

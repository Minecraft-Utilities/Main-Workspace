package xyz.mcutils.backend.metric.status;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.model.dto.response.Status;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Checks a service with a GET request. Only the status code and the time to receive it matter, so
 * any answer below 500, including a rate-limit 429, counts as reachable.
 *
 * <p>The result describes this one probe; {@link DegradationTracker} decides the status that is
 * published.
 */
@Component
public class ServiceProbe {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    static final long SLOW_LATENCY_MS = 3_000;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    /**
     * Runs one check. An unreachable service is an offline result, never an exception.
     */
    public ProbeResult probe(MonitoredService service) {
        return probe(service.url());
    }

    /**
     * Runs one check against a raw URL, for callers that only need to know it answered.
     */
    public ProbeResult probe(String url) {
        long startNanos = System.nanoTime();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
            HttpResponse<Void> response = this.httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return classify(response.statusCode(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return ProbeResult.offline();
        } catch (Exception exception) {
            return ProbeResult.offline();
        }
    }

    static ProbeResult classify(int statusCode, long latencyMs) {
        if (statusCode >= 500) {
            return ProbeResult.offline();
        }
        if (latencyMs > SLOW_LATENCY_MS) {
            return new ProbeResult(Status.DEGRADED, latencyMs);
        }
        return new ProbeResult(Status.ONLINE, latencyMs);
    }
}

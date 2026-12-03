package xyz.mcutils.backend.metric.vm.query;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.metric.vm.VmHttp;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Runs PromQL queries against VictoriaMetrics and records their latency and outcome.
 */
@Component
public class VictoriaMetricsQueryClient {
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private final VictoriaMetricsProperties properties;
    private final HttpClient httpClient;
    private final VmCallObserver vmCallObserver;

    public VictoriaMetricsQueryClient(VictoriaMetricsProperties properties, VmCallObserver vmCallObserver) {
        this.properties = properties;
        this.vmCallObserver = vmCallObserver;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
    }

    /**
     * Runs the query.
     *
     * @throws IllegalStateException when VictoriaMetrics cannot be reached or answers with an error
     */
    public VmQueryResponse execute(VictoriaMetricsQuery query) {
        long startedNanos = System.nanoTime();
        boolean success = false;
        try {
            VmQueryResponse response = executeInternal(query);
            success = true;
            return response;
        } finally {
            this.vmCallObserver.recordVmQuery(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos), success);
        }
    }

    private VmQueryResponse executeInternal(VictoriaMetricsQuery query) {
        URI uri = query.isRange() ? buildRangeUri(query) : buildInstantUri(query);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(this.properties.getQueryTimeout())
                .GET()
                .build();
        String body = VmHttp.send(this.httpClient, request, "VictoriaMetrics query");
        VmQueryResponse parsed;
        try {
            parsed = JSON_MAPPER.readValue(body, VmQueryResponse.class);
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "VictoriaMetrics query returned an unreadable response: " + exception.getMessage(), exception);
        }
        if (!"success".equals(parsed.status())) {
            throw new IllegalStateException("VictoriaMetrics query failed: "
                    + (parsed.error() != null ? parsed.error() : "unknown error"));
        }
        return parsed;
    }

    private URI buildInstantUri(VictoriaMetricsQuery query) {
        return URI.create(this.properties.getQueryUrl()
                + "?query=" + encode(query.promql())
                + "&time=" + query.at().getEpochSecond());
    }

    private URI buildRangeUri(VictoriaMetricsQuery query) {
        return URI.create(this.properties.getQueryRangeUrl()
                + "?query=" + encode(query.promql())
                + "&start=" + query.from().getEpochSecond()
                + "&end=" + query.to().getEpochSecond()
                + "&step=" + encode(query.stepParam()));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

package xyz.mcutils.backend.metric.vm;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsProperties;
import xyz.mcutils.backend.metric.vm.query.VmCallObserver;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.concurrent.TimeUnit;

/**
 * Writes Prometheus-format batches to VictoriaMetrics and records how each flush went.
 */
@Component
public class VictoriaMetricsWriteClient {
    private final VictoriaMetricsProperties properties;
    private final HttpClient httpClient;
    private final VmCallObserver vmCallObserver;

    public VictoriaMetricsWriteClient(VictoriaMetricsProperties properties, VmCallObserver vmCallObserver) {
        this.properties = properties;
        this.vmCallObserver = vmCallObserver;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
    }

    /**
     * Sends one prepared exposition body.
     *
     * @throws IllegalStateException when VictoriaMetrics cannot be reached or rejects the batch
     */
    public void flush(String body) {
        if (body.isEmpty()) {
            return;
        }
        long startedNanos = System.nanoTime();
        boolean success = false;
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(this.properties.getImportUrl()))
                    .header("Content-Type", "text/plain")
                    .timeout(this.properties.getWriteTimeout())
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            VmHttp.send(this.httpClient, request, "VictoriaMetrics import");
            success = true;
        } finally {
            this.vmCallObserver.recordVmWrite(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos), success);
        }
    }
}

package xyz.mcutils.backend.metric.vm;

import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsProperties;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Minimal HTTP server standing in for VictoriaMetrics, recording the last request it received.
 */
public final class VmTestServer implements AutoCloseable {
    public final AtomicReference<String> lastPath = new AtomicReference<>();
    public final AtomicReference<String> lastQuery = new AtomicReference<>();
    public final AtomicReference<String> lastBody = new AtomicReference<>();
    public final AtomicReference<String> lastContentType = new AtomicReference<>();

    private final HttpServer server;

    public VmTestServer(int statusCode, String responseBody) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.createContext("/", exchange -> {
            this.lastPath.set(exchange.getRequestURI().getPath());
            this.lastQuery.set(exchange.getRequestURI().getRawQuery());
            this.lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            this.lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        this.server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + this.server.getAddress().getPort();
    }

    public VictoriaMetricsProperties properties() {
        VictoriaMetricsProperties properties = new VictoriaMetricsProperties();
        properties.setUrl(baseUrl() + "/");
        return properties;
    }

    @Override
    public void close() {
        this.server.stop(0);
    }
}

package xyz.mcutils.backend.common;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import xyz.mcutils.backend.exception.impl.RateLimitException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
@Slf4j
public class WebRequest {

    @Value("${mc-utils.http-client.max-total-connections}")
    private int maxTotalConnections;

    @Value("${mc-utils.http-client.max-connections-per-route}")
    private int maxConnectionsPerRoute;

    @Value("${mc-utils.http-client.connect-timeout-ms}")
    private int connectTimeoutMs;

    @Value("${mc-utils.http-client.connection-request-timeout-ms}")
    private int connectionRequestTimeoutMs;

    @Value("${mc-utils.http-client.socket-timeout-ms}")
    private int socketTimeoutMs;

    @Value("${mc-utils.http-client.connection-time-to-live-seconds}")
    private int connectionTimeToLiveSeconds;

    @Value("${mc-utils.mojang-profile.http-client.max-total-connections:250}")
    private int mojangProfileMaxTotalConnections;

    @Value("${mc-utils.mojang-profile.http-client.max-connections-per-route:250}")
    private int mojangProfileMaxConnectionsPerRoute;

    @Value("${mc-utils.http-proxy:}")
    private String httpProxy;

    private RestClient client;
    private RestClient mojangProfileClient;

    @PostConstruct
    private void initHttpClient() {
        client = buildRestClient(maxTotalConnections, maxConnectionsPerRoute);
        mojangProfileClient = buildRestClient(mojangProfileMaxTotalConnections, mojangProfileMaxConnectionsPerRoute);
        log.info(
                "HTTP clients ready (shared pool: {} total / {} per route, mojang profile pool: {} total / {} per route)",
                maxTotalConnections,
                maxConnectionsPerRoute,
                mojangProfileMaxTotalConnections,
                mojangProfileMaxConnectionsPerRoute
        );
    }

    private RestClient buildRestClient(int maxTotal, int maxPerRoute) {
        SocketConfig socketConfig = SocketConfig.custom()
                .setSoTimeout(Timeout.of(socketTimeoutMs, TimeUnit.MILLISECONDS))
                .build();

        ConnectionConfig connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(Timeout.of(connectTimeoutMs, TimeUnit.MILLISECONDS))
                .build();

        PoolingHttpClientConnectionManager connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setMaxConnTotal(maxTotal)
                .setMaxConnPerRoute(maxPerRoute)
                .setDefaultSocketConfig(socketConfig)
                .setDefaultConnectionConfig(connectionConfig)
                .build();

        RequestConfig requestConfig = RequestConfig.custom()
                .setResponseTimeout(Timeout.of(socketTimeoutMs, TimeUnit.MILLISECONDS))
                .setConnectionRequestTimeout(Timeout.of(connectionRequestTimeoutMs, TimeUnit.MILLISECONDS))
                .build();

        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .evictIdleConnections(Timeout.of(connectionTimeToLiveSeconds, TimeUnit.SECONDS))
                .evictExpiredConnections()
                .build();

        HttpComponentsClientHttpRequestFactory requestFactory = new HttpComponentsClientHttpRequestFactory(httpClient);
        requestFactory.setConnectionRequestTimeout(connectionRequestTimeoutMs);

        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Starts an unpaced request on the shared connection pool.
     */
    public RequestBuilder request(String url) {
        return new RequestBuilder(url, client, null);
    }

    /**
     * Starts a request on the shared connection pool.
     *
     * @param rateLimiter the caller's limiter; it paces this request and learns from its outcome
     */
    public RequestBuilder request(String url, AdaptiveRateLimiter rateLimiter) {
        return new RequestBuilder(url, client, rateLimiter);
    }

    /**
     * Starts a request on the dedicated Mojang profile connection pool.
     *
     * @param rateLimiter the caller's limiter; it paces this request and learns from its outcome
     */
    public RequestBuilder mojangProfileRequest(String url, AdaptiveRateLimiter rateLimiter) {
        return new RequestBuilder(url, mojangProfileClient, rateLimiter);
    }

    private static final int MAX_ERROR_BODY_LENGTH = 200;

    public enum Method { GET, POST, HEAD }

    public class RequestBuilder {

        private final RestClient restClient;
        private final String url;
        private Method method = Method.GET;
        private Object body;
        private boolean useProxy;
        private final AdaptiveRateLimiter rateLimiter;

        private RequestBuilder(String url, RestClient restClient, AdaptiveRateLimiter rateLimiter) {
            this.url = url;
            this.restClient = restClient;
            this.rateLimiter = rateLimiter;
        }

        /**
         * Waits for the caller's rate limiter, runs the request and feeds the outcome back: 2xx
         * speeds it up; 429, 5xx and transport failures slow it down; other statuses (404
         * and friends) say nothing about the upstream's load.
         */
        private <R> R paced(Supplier<R> call) {
            if (this.rateLimiter == null) {
                return call.get();
            }
            this.rateLimiter.acquire();
            try {
                return call.get();
            } catch (RateLimitException exception) {
                throw exception;
            } catch (ResourceAccessException exception) {
                this.rateLimiter.slowDown();
                throw exception;
            }
        }

        private void report(HttpStatusCode status) {
            if (this.rateLimiter == null) {
                return;
            }
            if (status.is2xxSuccessful()) {
                this.rateLimiter.speedUp();
            } else if (status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS) || status.is5xxServerError()) {
                this.rateLimiter.slowDown();
            }
        }

        public RequestBuilder get() {
            this.method = Method.GET;
            return this;
        }

        public RequestBuilder post(Object jsonBody) {
            this.method = Method.POST;
            this.body = jsonBody;
            return this;
        }

        public RequestBuilder post(MultiValueMap<String, String> formBody) {
            this.method = Method.POST;
            this.body = formBody;
            return this;
        }

        public RequestBuilder head() {
            this.method = Method.HEAD;
            return this;
        }

        public RequestBuilder useProxy() {
            this.useProxy = true;
            return this;
        }

        public <T> T as(Class<T> clazz) {
            return paced(() -> createSpec().exchange((req, response) -> {
                HttpStatusCode status = response.getStatusCode();
                report(status);
                if (status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS)) {
                    throw new RateLimitException("Rate limit was reached");
                }
                if (status.isError() || status.isSameCodeAs(HttpStatus.NO_CONTENT)) {
                    return null;
                }
                MediaType ct = response.getHeaders().getContentType();
                if (ct == null || !ct.isCompatibleWith(MediaType.APPLICATION_JSON)) {
                    return null;
                }
                return response.bodyTo(clazz);
            }));
        }

        /**
         * Like {@link #as(Class)}, but fails loudly. A rate limit raises
         * {@link RateLimitException}; any other non-2xx status or a body that is not
         * JSON raises {@link IllegalStateException} carrying the status, content type
         * and the start of the response body.
         */
        public <T> T asRequired(Class<T> clazz) {
            return paced(() -> createSpec().exchange((req, response) -> {
                HttpStatusCode status = response.getStatusCode();
                report(status);
                if (status.isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS)) {
                    throw new RateLimitException("Rate limit was reached");
                }
                MediaType contentType = response.getHeaders().getContentType();
                if (!status.is2xxSuccessful() || contentType == null || !contentType.isCompatibleWith(MediaType.APPLICATION_JSON)) {
                    String responseBody = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (responseBody.length() > MAX_ERROR_BODY_LENGTH) {
                        responseBody = responseBody.substring(0, MAX_ERROR_BODY_LENGTH);
                    }
                    throw new IllegalStateException("HTTP " + status + " (" + contentType + ") from " + url + ": " + responseBody);
                }
                return response.bodyTo(clazz);
            }));
        }

        public <T> ResponseEntity<T> asResponse(Class<T> clazz) {
            var spec = restClient.method(toHttpMethod()).uri(resolveUrl());
            if (body != null) {
                if (body instanceof MultiValueMap) {
                    spec.contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body);
                } else {
                    spec.contentType(MediaType.APPLICATION_JSON).body(body);
                }
            }
            return paced(() -> {
                ResponseEntity<T> response = spec.retrieve()
                        .onStatus(HttpStatusCode::isError, (req, res) -> {})
                        .toEntity(clazz);
                report(response.getStatusCode());
                return response;
            });
        }

        public byte[] asBytes() {
            try {
                ResponseEntity<byte[]> response = paced(() -> restClient.method(toHttpMethod()).uri(resolveUrl())
                        .retrieve()
                        .onStatus(HttpStatusCode::isError, (req, res) -> {})
                        .toEntity(byte[].class));
                report(response.getStatusCode());

                if (response.getStatusCode().isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS)) {
                    throw new RateLimitException("Rate limit reached fetching: " + url);
                }
                if (!response.getStatusCode().is2xxSuccessful()) {
                    log.warn("Unexpected status {} fetching {}", response.getStatusCode(), url);
                    return null;
                }
                return response.getBody();
            } catch (RateLimitException e) {
                throw e;
            } catch (Exception e) {
                log.warn("Error fetching {}: {}", url, e.getMessage());
                return null;
            }
        }

        public boolean exists() {
            try {
                ResponseEntity<Void> response = paced(() -> restClient.head().uri(resolveUrl())
                        .retrieve()
                        .onStatus(HttpStatusCode::isError, (req, res) -> {})
                        .toBodilessEntity());
                report(response.getStatusCode());
                return response.getStatusCode().isSameCodeAs(HttpStatus.OK);
            } catch (Exception e) {
                return false;
            }
        }

        private RestClient.RequestBodySpec createSpec() {
            RestClient.RequestBodySpec spec = restClient.method(toHttpMethod()).uri(resolveUrl()).accept(MediaType.APPLICATION_JSON);
            if (body != null) {
                if (body instanceof MultiValueMap) {
                    spec = spec.contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body);
                } else {
                    spec = spec.contentType(MediaType.APPLICATION_JSON).body(body);
                }
            }
            return spec;
        }

        private String resolveUrl() {
            if (useProxy && StringUtils.hasText(httpProxy)) {
                String base = httpProxy.endsWith("/") ? httpProxy.substring(0, httpProxy.length() - 1) : httpProxy;
                String encoded = URLEncoder.encode(url, StandardCharsets.UTF_8).replace("+", "%20");
                return base + "/" + encoded;
            }
            return url;
        }

        private org.springframework.http.HttpMethod toHttpMethod() {
            return switch (method) {
                case POST -> org.springframework.http.HttpMethod.POST;
                case HEAD -> org.springframework.http.HttpMethod.HEAD;
                default -> org.springframework.http.HttpMethod.GET;
            };
        }
    }
}

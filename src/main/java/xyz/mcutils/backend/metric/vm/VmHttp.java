package xyz.mcutils.backend.metric.vm;

import lombok.experimental.UtilityClass;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * The one place VictoriaMetrics requests are sent, so every call applies the same 2xx check and
 * keeps the cause of a transport failure.
 */
@UtilityClass
public class VmHttp {

    /**
     * Sends the request and returns the body of a 2xx answer.
     *
     * @param action what the call does, used to word the failure message
     * @throws IllegalStateException when the call cannot be made or the answer is not 2xx
     */
    public static String send(HttpClient httpClient, HttpRequest request, String action) {
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("%s was interrupted".formatted(action), exception);
        } catch (IOException exception) {
            throw new IllegalStateException("%s failed: %s".formatted(action, exception.getMessage()), exception);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "%s failed with status %d: %s".formatted(action, response.statusCode(), response.body()));
        }
        return response.body();
    }
}

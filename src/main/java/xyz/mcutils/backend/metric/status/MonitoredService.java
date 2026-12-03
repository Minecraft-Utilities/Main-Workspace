package xyz.mcutils.backend.metric.status;

import java.net.URI;

/**
 * A service that is probed on a schedule.
 *
 * @param id   stable identifier, stored as the series' {@code service} label
 * @param name human-readable name
 * @param url  the address that is requested
 */
public record MonitoredService(String id, String name, String url) {

    public String host() {
        return URI.create(this.url).getHost();
    }
}

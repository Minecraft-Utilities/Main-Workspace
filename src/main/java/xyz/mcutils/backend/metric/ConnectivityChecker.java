package xyz.mcutils.backend.metric;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.metric.status.ProbeResult;
import xyz.mcutils.backend.metric.status.ServiceProbe;
import xyz.mcutils.backend.model.dto.response.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/**
 * Tells whether this host can reach the internet at all, so collectors can tell their own outage
 * apart from the services they monitor being down. The hosts are independent of each other, so one
 * answering is enough.
 */
@Component
public class ConnectivityChecker {
    private static final List<String> HOSTS = List.of(
            "https://www.cloudflare.com/cdn-cgi/trace",
            "https://www.google.com/generate_204",
            "https://one.one.one.one/"
    );

    private final ServiceProbe serviceProbe;

    public ConnectivityChecker(ServiceProbe serviceProbe) {
        this.serviceProbe = serviceProbe;
    }

    /**
     * Probes every host in parallel and returns as soon as one answers below 500.
     *
     * @return whether this host reached at least one of the probe hosts
     */
    public boolean isOnline() {
        List<Future<ProbeResult>> pending = new ArrayList<>(HOSTS.size());
        for (String host : HOSTS) {
            pending.add(Main.EXECUTOR.submit(() -> this.serviceProbe.probe(host)));
        }
        try {
            for (Future<ProbeResult> future : pending) {
                try {
                    if (future.get().status() != Status.OFFLINE) {
                        return true;
                    }
                } catch (ExecutionException exception) {
                    // ServiceProbe catches everything, so a failure here says nothing about the next host.
                }
            }
            return false;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            pending.forEach(future -> future.cancel(true));
        }
    }
}

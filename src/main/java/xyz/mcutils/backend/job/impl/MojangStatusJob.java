package xyz.mcutils.backend.job.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.ConnectivityChecker;
import xyz.mcutils.backend.metric.collector.MetricsPusher;
import xyz.mcutils.backend.metric.config.MetricsProperties;
import xyz.mcutils.backend.metric.series.MojangServiceSeries;
import xyz.mcutils.backend.metric.status.DegradationTracker;
import xyz.mcutils.backend.metric.status.MojangServices;
import xyz.mcutils.backend.metric.status.MonitoredService;
import xyz.mcutils.backend.metric.status.ProbeResult;
import xyz.mcutils.backend.metric.status.ServiceProbe;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;
import xyz.mcutils.backend.model.dto.response.Status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/**
 * Probes every Mojang service in parallel and pushes the results to VictoriaMetrics on the configured
 * {@code mc-utils.metrics.refresh-interval}. Probing in parallel keeps a slow service from delaying the
 * others. A round where this host itself is offline is discarded, because our own connectivity loss
 * would otherwise be recorded as Mojang being down. Latency only degrades a service after a run of
 * slow probes, which {@link DegradationTracker} keeps.
 */
@Component
@Slf4j
public class MojangStatusJob implements Job {
    private final MetricsProperties metricsProperties;
    private final MetricsPusher metricsPusher;
    private final ConnectivityChecker connectivityChecker;
    private final ServiceProbe serviceProbe;
    private final DegradationTracker degradationTracker;

    public MojangStatusJob(
            MetricsProperties metricsProperties,
            MetricsPusher metricsPusher,
            ConnectivityChecker connectivityChecker,
            ServiceProbe serviceProbe,
            DegradationTracker degradationTracker
    ) {
        this.metricsProperties = metricsProperties;
        this.metricsPusher = metricsPusher;
        this.connectivityChecker = connectivityChecker;
        this.serviceProbe = serviceProbe;
        this.degradationTracker = degradationTracker;
    }

    @Override
    public String name() {
        return "mojang-status";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(this.metricsProperties.getRefreshInterval(), Duration.ZERO);
    }

    @Override
    public JobResult run(JobContext context) {
        this.metricsPusher.push(this::write);
        return JobResult.WORKED;
    }

    private void write(MetricWriteContext context) {
        List<Future<ProbeResult>> pending = new ArrayList<>(MojangServices.ALL.size());
        for (MonitoredService service : MojangServices.ALL) {
            pending.add(Main.EXECUTOR.submit(() -> this.serviceProbe.probe(service)));
        }

        List<ProbeResult> results = new ArrayList<>(MojangServices.ALL.size());
        for (int index = 0; index < MojangServices.ALL.size(); index++) {
            MonitoredService service = MojangServices.ALL.get(index);
            ProbeResult result;
            try {
                result = pending.get(index).get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                pending.forEach(future -> future.cancel(true));
                return;
            } catch (ExecutionException exception) {
                log.warn("Probe of {} failed unexpectedly", service.id(), exception.getCause());
                result = ProbeResult.offline();
            }
            results.add(result);
        }

        boolean anyOffline = results.stream().anyMatch(result -> result.status() == Status.OFFLINE);
        if (anyOffline && !this.connectivityChecker.isOnline()) {
            log.warn("Discarding Mojang status round: this host cannot reach the internet");
            return;
        }

        // Only a kept round feeds the slow-probe runs, so a discarded round leaves them as they were.
        for (int index = 0; index < MojangServices.ALL.size(); index++) {
            MonitoredService service = MojangServices.ALL.get(index);
            ProbeResult result = results.get(index);
            MojangServiceSeries.write(context, service.id(), new ProbeResult(
                    this.degradationTracker.apply(service.id(), result), result.latencyMs()));
        }
    }
}

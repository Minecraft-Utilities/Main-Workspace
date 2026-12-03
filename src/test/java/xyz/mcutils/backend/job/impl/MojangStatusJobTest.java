package xyz.mcutils.backend.job.impl;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.metric.ConnectivityChecker;
import xyz.mcutils.backend.metric.collector.MetricsCollector;
import xyz.mcutils.backend.metric.collector.MetricsPusher;
import xyz.mcutils.backend.metric.config.MetricsProperties;
import xyz.mcutils.backend.metric.status.DegradationTracker;
import xyz.mcutils.backend.metric.status.MojangServices;
import xyz.mcutils.backend.metric.status.MonitoredService;
import xyz.mcutils.backend.metric.status.ProbeResult;
import xyz.mcutils.backend.metric.status.ServiceProbe;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;
import xyz.mcutils.backend.model.dto.response.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MojangStatusJobTest {
    private static final MetricsProperties METRICS_PROPERTIES = new MetricsProperties();

    @Test
    void offlineRoundWritesNothing() {
        ConnectivityChecker checker = mock(ConnectivityChecker.class);
        when(checker.isOnline()).thenReturn(false);
        ServiceProbe serviceProbe = mock(ServiceProbe.class);
        when(serviceProbe.probe(any(MonitoredService.class))).thenReturn(ProbeResult.offline());
        BufferPusher pusher = new BufferPusher();
        MojangStatusJob job = new MojangStatusJob(
                METRICS_PROPERTIES, pusher.pusher(), checker, serviceProbe, new DegradationTracker());

        assertEquals(JobResult.WORKED, job.run(null));

        assertEquals("", pusher.output());
        verify(checker, times(1)).isOnline();
    }

    @Test
    void onlineRoundWithDownTargetWritesEveryProbe() {
        ConnectivityChecker checker = mock(ConnectivityChecker.class);
        when(checker.isOnline()).thenReturn(true);
        ServiceProbe serviceProbe = mock(ServiceProbe.class);
        when(serviceProbe.probe(any(MonitoredService.class))).thenAnswer(invocation -> {
            MonitoredService service = invocation.getArgument(0);
            return service.id().equals("api") ? ProbeResult.offline() : new ProbeResult(Status.ONLINE, 100L);
        });
        BufferPusher pusher = new BufferPusher();
        MojangStatusJob job = new MojangStatusJob(
                METRICS_PROPERTIES, pusher.pusher(), checker, serviceProbe, new DegradationTracker());

        job.run(null);

        String output = pusher.output();
        assertTrue(output.contains("mc_utils_mojang_status{environment=\"test\",service=\"api\"} 0 10"));
        assertEquals(MojangServices.ALL.size() * 2 - 1, output.lines().count());
        verify(checker, times(1)).isOnline();
    }

    @Test
    void allUpRoundNeverChecksConnectivity() {
        ConnectivityChecker checker = mock(ConnectivityChecker.class);
        ServiceProbe serviceProbe = mock(ServiceProbe.class);
        when(serviceProbe.probe(any(MonitoredService.class))).thenReturn(new ProbeResult(Status.ONLINE, 100L));
        BufferPusher pusher = new BufferPusher();
        MojangStatusJob job = new MojangStatusJob(
                METRICS_PROPERTIES, pusher.pusher(), checker, serviceProbe, new DegradationTracker());

        job.run(null);

        assertEquals(MojangServices.ALL.size() * 2, pusher.output().lines().count());
        verify(checker, never()).isOnline();
    }

    @Test
    void slowProbeKeepsItsPingButIsWrittenOnlineBeforeTheStreakIsMet() {
        ConnectivityChecker checker = mock(ConnectivityChecker.class);
        ServiceProbe serviceProbe = mock(ServiceProbe.class);
        when(serviceProbe.probe(any(MonitoredService.class))).thenReturn(new ProbeResult(Status.DEGRADED, 2_000L));
        BufferPusher pusher = new BufferPusher();
        MojangStatusJob job = new MojangStatusJob(
                METRICS_PROPERTIES, pusher.pusher(), checker, serviceProbe, new DegradationTracker());

        job.run(null);

        String output = pusher.output();
        assertTrue(output.contains("mc_utils_mojang_status{environment=\"test\",service=\"api\"} 2 10"));
        assertTrue(output.contains("mc_utils_mojang_ping_ms{environment=\"test\",service=\"api\"} 2000 10"));
    }

    @Test
    void discardedRoundLeavesSlowStreaksUntouched() {
        ConnectivityChecker checker = mock(ConnectivityChecker.class);
        when(checker.isOnline()).thenReturn(false);
        ServiceProbe serviceProbe = mock(ServiceProbe.class);
        when(serviceProbe.probe(any(MonitoredService.class))).thenReturn(ProbeResult.offline());
        DegradationTracker degradationTracker = mock(DegradationTracker.class);
        BufferPusher pusher = new BufferPusher();
        MojangStatusJob job = new MojangStatusJob(
                METRICS_PROPERTIES, pusher.pusher(), checker, serviceProbe, degradationTracker);

        job.run(null);

        verifyNoInteractions(degradationTracker);
    }

    private static final class BufferPusher {
        private final MetricsPusher metricsPusher = mock(MetricsPusher.class);
        private String output = "";

        private BufferPusher() {
            doAnswer(invocation -> {
                StringBuilder buffer = new StringBuilder();
                invocation.getArgument(0, MetricsCollector.class)
                        .write(new MetricWriteContext(buffer, "test", 10L));
                this.output = buffer.toString();
                return null;
            }).when(this.metricsPusher).push(any());
        }

        private MetricsPusher pusher() {
            return this.metricsPusher;
        }

        private String output() {
            return this.output;
        }
    }
}

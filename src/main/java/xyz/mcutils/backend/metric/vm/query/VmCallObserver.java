package xyz.mcutils.backend.metric.vm.query;

/**
 * Observes the calls the VictoriaMetrics clients make, so they can be counted without the clients
 * knowing who counts.
 */
public interface VmCallObserver {
    void recordVmQuery(long durationMs, boolean success);

    void recordVmWrite(long durationMs, boolean success);
}

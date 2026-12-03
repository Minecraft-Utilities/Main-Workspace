package xyz.mcutils.backend.job.impl;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.event.EventRelay;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;

import java.time.Duration;

/**
 * Relays the event outbox into ClickHouse every second, draining it without pause while batches
 * come back full.
 */
@Component
public class EventRelayJob implements Job {
    private final EventRelay relay;

    public EventRelayJob(EventRelay relay) {
        this.relay = relay;
    }

    @Override
    public String name() {
        return "event-relay";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    @Override
    public JobResult run(JobContext context) throws Exception {
        return this.relay.relay(context::isRunning) ? JobResult.WORKED : JobResult.IDLE;
    }
}

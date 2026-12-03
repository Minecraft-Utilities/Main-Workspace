package xyz.mcutils.backend.job.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.service.PopularSkins;

import java.time.Duration;

/**
 * Reloads the popular skin set the refresh scheduler uses.
 */
@Component
public class PopularSkinsReloadJob implements Job {
    private final PopularSkins popularSkins;
    private final Duration interval;

    public PopularSkinsReloadJob(
            PopularSkins popularSkins,
            @Value("${mc-utils.player-refresh.popular-skins.reload-interval:5m}") Duration interval
    ) {
        this.popularSkins = popularSkins;
        this.interval = interval;
    }

    @Override
    public String name() {
        return "popular-skins-reload";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(this.interval, Duration.ZERO);
    }

    @Override
    public JobResult run(JobContext context) {
        this.popularSkins.reload();
        return JobResult.WORKED;
    }
}

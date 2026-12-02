package xyz.mcutils.backend.leaderboard.impl.player.monthlyviews;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.repository.postgres.PlayerViewEventRepository;

import java.time.Instant;

/**
 * Rebuilds the monthly views leaderboard and drops view events that fell out of its window.
 */
@Component
@Slf4j
public class MonthlyViewsRebuildJob implements Job {
    private final MonthlyViewsLeaderboard monthlyViewsLeaderboard;
    private final PlayerViewEventRepository playerViewEventRepository;

    public MonthlyViewsRebuildJob(MonthlyViewsLeaderboard monthlyViewsLeaderboard, PlayerViewEventRepository playerViewEventRepository) {
        this.monthlyViewsLeaderboard = monthlyViewsLeaderboard;
        this.playerViewEventRepository = playerViewEventRepository;
    }

    @Override
    public String name() {
        return "player-views-rebuild";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.cron("0 0 * * * *");
    }

    @Override
    public JobResult run(JobContext context) {
        long before = System.currentTimeMillis();
        this.monthlyViewsLeaderboard.rebuild();
        int pruned = this.playerViewEventRepository.deleteViewedBefore(Instant.now().minus(MonthlyViewsLeaderboard.VIEW_WINDOW));
        log.info("Updated monthly views for players in {}ms (pruned {} expired events)", System.currentTimeMillis() - before, pruned);
        return JobResult.WORKED;
    }
}

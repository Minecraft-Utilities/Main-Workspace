package xyz.mcutils.backend.leaderboard.impl.cape;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import xyz.mcutils.backend.leaderboard.LeaderboardRegistry;

import java.util.List;

/**
 * Registers the cape leaderboards. The bean takes the list of cape leaderboards, so Spring resolves
 * them by generic type and cannot mix in leaderboards for other entity types.
 */
@Configuration
public class CapeLeaderboardConfiguration {

    @Bean
    public LeaderboardRegistry<Long> capeLeaderboards(List<CapeLeaderboard> leaderboards) {
        return new LeaderboardRegistry<Long>(leaderboards);
    }
}

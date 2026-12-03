package xyz.mcutils.backend.leaderboard.impl.player;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import xyz.mcutils.backend.leaderboard.LeaderboardRegistry;

import java.util.List;

/**
 * Registers the player leaderboards. The bean takes the list of player leaderboards, so Spring resolves
 * them by marker type and cannot mix in leaderboards for other entity types.
 */
@Configuration
public class PlayerLeaderboardConfiguration {

    @Bean
    public LeaderboardRegistry<Long> playerLeaderboards(List<PlayerLeaderboard> leaderboards) {
        return new LeaderboardRegistry<Long>(leaderboards);
    }
}

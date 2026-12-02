package xyz.mcutils.backend.leaderboard.impl.skin;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import xyz.mcutils.backend.leaderboard.LeaderboardRegistry;

import java.util.List;

/**
 * Registers the skin leaderboards. The bean takes the list of skin leaderboards, so Spring resolves
 * them by generic type and cannot mix in leaderboards for other entity types.
 */
@Configuration
public class SkinLeaderboardConfiguration {

    @Bean
    public LeaderboardRegistry<Long> skinLeaderboards(List<SkinLeaderboard> leaderboards) {
        return new LeaderboardRegistry<Long>(leaderboards);
    }
}

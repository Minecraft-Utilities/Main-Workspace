package xyz.mcutils.backend.model.dto.response;

/**
 * Statistics about MC Utils.
 *
 * @param seenPlayers      the amount of players in the database
 * @param seenSkins        the amount of skins in the database
 * @param seenCapes        the amount of capes in the database
 * @param playersPerSecond recent growth rate of {@code seenPlayers}, so clients can extrapolate between polls
 * @param skinsPerSecond   recent growth rate of {@code seenSkins}, so clients can extrapolate between polls
 */
public record StatisticsResponse(long seenPlayers, long seenSkins, long seenCapes, double playersPerSecond, double skinsPerSecond) {}

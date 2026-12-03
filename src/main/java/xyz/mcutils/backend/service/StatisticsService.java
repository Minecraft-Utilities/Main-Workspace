package xyz.mcutils.backend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.model.dto.response.StatisticsResponse;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository;

/**
 * Tracked totals and growth rates, read from ClickHouse on every call.
 */
@Service
@RequiredArgsConstructor
public class StatisticsService {
    private final StatsRepository statsRepository;

    public long getTrackedPlayerCount() {
        return this.statsRepository.totals().players();
    }

    public long getTrackedSkinCount() {
        return this.statsRepository.totals().skins();
    }

    public long getTrackedCapeCount() {
        return this.statsRepository.totals().capes();
    }

    public long getNameChangesCount() {
        return this.statsRepository.totals().nameChanges();
    }

    /**
     * Gets the statistics for the app, with growth rates averaged over the last hour.
     */
    public StatisticsResponse getStatistics() {
        StatsRepository.Totals totals = this.statsRepository.totals();
        StatsRepository.Rates rates = this.statsRepository.rates();
        return new StatisticsResponse(totals.players(), totals.skins(), totals.capes(), rates.players(), rates.skins());
    }
}

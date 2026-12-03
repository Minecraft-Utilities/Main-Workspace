package xyz.mcutils.backend.service;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.model.dto.response.StatisticsResponse;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository.Rates;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository.Totals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatisticsServiceTest {
    @Test
    void statisticsAreTheRepositoryTotalsAndRates() {
        StatsRepository statsRepository = mock(StatsRepository.class);
        when(statsRepository.totals()).thenReturn(new Totals(10, 20, 30, 40));
        when(statsRepository.rates()).thenReturn(new Rates(0.5, 1.5, 2.5, 3.5));

        StatisticsResponse response = new StatisticsService(statsRepository).getStatistics();

        assertEquals(new StatisticsResponse(10, 20, 30, 0.5, 1.5), response);
    }

    @Test
    void everyGetterReadsTheRepositoryAgain() {
        StatsRepository statsRepository = mock(StatsRepository.class);
        when(statsRepository.totals()).thenReturn(new Totals(1, 2, 3, 4), new Totals(5, 6, 7, 8));
        StatisticsService service = new StatisticsService(statsRepository);

        assertEquals(1, service.getTrackedPlayerCount());
        assertEquals(6, service.getTrackedSkinCount());
        verify(statsRepository, times(2)).totals();
    }

    @Test
    void metricGettersReturnEachTotal() {
        StatsRepository statsRepository = mock(StatsRepository.class);
        when(statsRepository.totals()).thenReturn(new Totals(1, 2, 3, 4));
        StatisticsService service = new StatisticsService(statsRepository);

        assertEquals(3, service.getTrackedCapeCount());
        assertEquals(4, service.getNameChangesCount());
    }
}

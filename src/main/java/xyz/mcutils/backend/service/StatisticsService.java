package xyz.mcutils.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.model.dto.response.StatisticsResponse;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository;

import java.time.Duration;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;

/**
 * Tracked totals and growth rates, memoized so a metrics scrape and the statistics endpoint share one
 * ClickHouse read per {@value #MEMO_SECONDS} seconds.
 */
@Service
@Slf4j
public class StatisticsService {
    private static final long MEMO_SECONDS = 15;
    private static final long MEMO_NANOS = Duration.ofSeconds(MEMO_SECONDS).toNanos();
    private static final long WARNING_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();

    private final StatsRepository statsRepository;
    private final LongSupplier nanoClock;
    private final Object loadLock = new Object();

    private volatile Memo memo;
    private volatile long lastWarningNanos;
    private volatile boolean warned;

    @Autowired
    public StatisticsService(StatsRepository statsRepository) {
        this(statsRepository, System::nanoTime);
    }

    StatisticsService(StatsRepository statsRepository, LongSupplier nanoClock) {
        this.statsRepository = statsRepository;
        this.nanoClock = nanoClock;
    }

    private record Memo(StatsRepository.Snapshot snapshot, long loadedAtNanos) {}

    /**
     * The tracked-player total for a gauge. Never throws: when ClickHouse is unreachable it keeps the last
     * value read, or is NaN before the first read.
     */
    public double trackedPlayers() {
        return gauge((totals) -> totals.players());
    }

    /**
     * The tracked-skin total for a gauge, with the failure behaviour of {@link #trackedPlayers()}.
     */
    public double trackedSkins() {
        return gauge((totals) -> totals.skins());
    }

    /**
     * The tracked-cape total for a gauge, with the failure behaviour of {@link #trackedPlayers()}.
     */
    public double trackedCapes() {
        return gauge((totals) -> totals.capes());
    }

    /**
     * The name-change total for a gauge, with the failure behaviour of {@link #trackedPlayers()}.
     */
    public double nameChanges() {
        return gauge((totals) -> totals.nameChanges());
    }

    /**
     * Gets the statistics for the app, with growth rates averaged over the last hour.
     *
     * @throws RuntimeException when ClickHouse cannot be read and no read is memoized
     */
    public StatisticsResponse getStatistics() {
        Memo current = current();
        return new StatisticsResponse(
                current.snapshot().totals().players(), current.snapshot().totals().skins(), current.snapshot().totals().capes(),
                current.snapshot().rates().players(), current.snapshot().rates().skins());
    }

    private double gauge(ToLongFunction<StatsRepository.Totals> total) {
        try {
            return total.applyAsLong(current().snapshot().totals());
        } catch (RuntimeException exception) {
            warnRateLimited(exception);
            Memo last = this.memo;
            return last != null ? total.applyAsLong(last.snapshot().totals()) : Double.NaN;
        }
    }

    private Memo current() {
        Memo seen = this.memo;
        if (seen != null && isFresh(seen)) {
            return seen;
        }
        synchronized (this.loadLock) {
            // A caller that waited on the lock finds the read the previous holder just made.
            Memo reloaded = this.memo;
            if (reloaded != null && isFresh(reloaded)) {
                return reloaded;
            }
            Memo loaded = new Memo(this.statsRepository.snapshot(), this.nanoClock.getAsLong());
            this.memo = loaded;
            return loaded;
        }
    }

    private boolean isFresh(Memo candidate) {
        return this.nanoClock.getAsLong() - candidate.loadedAtNanos() < MEMO_NANOS;
    }

    private void warnRateLimited(RuntimeException exception) {
        long now = this.nanoClock.getAsLong();
        if (this.warned && now - this.lastWarningNanos < WARNING_INTERVAL_NANOS) {
            return;
        }
        this.warned = true;
        this.lastWarningNanos = now;
        log.warn("Failed to read the tracked statistics, serving the last value: {}", exception.toString());
    }
}

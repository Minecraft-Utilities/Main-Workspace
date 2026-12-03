package xyz.mcutils.backend.service;

import lombok.Getter;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.model.dto.response.StatisticsResponse;
import xyz.mcutils.backend.repository.postgres.CapeRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRepository;
import xyz.mcutils.backend.repository.postgres.SkinRepository;
import xyz.mcutils.backend.repository.postgres.SkinTrendingRepository;
import xyz.mcutils.backend.repository.postgres.UsernameChangeEventRepository;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;

@Service
@Getter
public class StatisticsService {

    public static StatisticsService INSTANCE;

    private final PlayerRepository playerRepository;
    private final SkinRepository skinRepository;
    private final SkinTrendingRepository skinTrendingRepository;
    private final CapeRepository capeRepository;
    private final UsernameChangeEventRepository usernameChangeEventRepository;

    private final AtomicLong trackedPlayerCount = new AtomicLong();
    private final AtomicLong trackedSkinCount = new AtomicLong();
    private final AtomicLong trackedCapeCount = new AtomicLong();
    private final AtomicLong trendingSkinCount = new AtomicLong();
    private final AtomicLong nameChangesCount = new AtomicLong();

    private static final long SAMPLE_INTERVAL_MS = 60_000;
    private static final long VELOCITY_WINDOW_MS = TimeUnit.HOURS.toMillis(1);
    private static final double MIN_VELOCITY_SPAN_SECONDS = 60;

    private record CountSample(long timeMillis, long players, long skins) {}

    private final ArrayDeque<CountSample> samples = new ArrayDeque<>();

    private volatile boolean trackedPlayerCountLoaded;
    private volatile boolean trackedSkinCountLoaded;
    private volatile boolean trackedCapeCountLoaded;

    public long getTrackedPlayerCount() {
        return this.trackedPlayerCount.get();
    }

    public long getTrackedSkinCount() {
        return this.trackedSkinCount.get();
    }

    public long getTrackedCapeCount() {
        return this.trackedCapeCount.get();
    }

    public long getTrendingSkinCount() {
        return this.trendingSkinCount.get();
    }

    public long getNameChangesCount() {
        return this.nameChangesCount.get();
    }

    public StatisticsService(PlayerRepository playerRepository, SkinRepository skinRepository, SkinTrendingRepository skinTrendingRepository, CapeRepository capeRepository, UsernameChangeEventRepository usernameChangeEventRepository) {
        this.playerRepository = playerRepository;
        this.skinRepository = skinRepository;
        this.skinTrendingRepository = skinTrendingRepository;
        this.capeRepository = capeRepository;
        this.usernameChangeEventRepository = usernameChangeEventRepository;
        INSTANCE = this;
    }

    @Scheduled(fixedRate = SAMPLE_INTERVAL_MS)
    void recordSample() {
        long now = System.currentTimeMillis();
        synchronized (this.samples) {
            // Counters are zero until the initial DB load finishes; sampling then would read the load as growth.
            if (!this.trackedPlayerCountLoaded || !this.trackedSkinCountLoaded) {
                return;
            }
            this.samples.addLast(new CountSample(now, getTrackedPlayerCount(), getTrackedSkinCount()));
            while (now - this.samples.peekFirst().timeMillis() > VELOCITY_WINDOW_MS) {
                this.samples.removeFirst();
            }
        }
    }

    public static void addTrackedPlayerCount(long delta) {
        if (delta == 0) {
            return;
        }
        INSTANCE.trackedPlayerCount.addAndGet(delta);
    }

    public static void addTrackedSkinCount(long delta) {
        if (delta == 0) {
            return;
        }
        INSTANCE.trackedSkinCount.addAndGet(delta);
    }

    public static void addTrackedCapeCount(long delta) {
        if (delta == 0) {
            return;
        }
        INSTANCE.trackedCapeCount.addAndGet(delta);
    }

    public static void addNameChangesCount(long delta) {
        if (delta == 0) {
            return;
        }
        INSTANCE.nameChangesCount.addAndGet(delta);
    }

    /**
     * Loads the initial DB-backed counters. Must NOT run during bean creation: repository
     * calls on virtual threads resolve late singletons (transaction machinery, customizers)
     * whose creation needs the singleton lock held by the bean-creation thread — joining on
     * them from {@code @PostConstruct} deadlocked startup, leaving a Hikari connection open
     * until the leak detector fired. Fires once at {@code ApplicationReadyEvent}, when every
     * singleton exists, and never blocks: each count sets its counter when it finishes.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void loadInitialCounts() {
        CompletableFuture.supplyAsync(this.playerRepository::count, Main.EXECUTOR)
                .thenAccept(count -> {
                    this.trackedPlayerCount.set(count);
                    this.trackedPlayerCountLoaded = true;
                });
        CompletableFuture.supplyAsync(this.skinRepository::count, Main.EXECUTOR)
                .thenAccept(count -> {
                    this.trackedSkinCount.set(count);
                    this.trackedSkinCountLoaded = true;
                });
        CompletableFuture.supplyAsync(this.capeRepository::count, Main.EXECUTOR)
                .thenAccept(count -> {
                    this.trackedCapeCount.set(count);
                    this.trackedCapeCountLoaded = true;
                });
        CompletableFuture.supplyAsync(this.skinTrendingRepository::count, Main.EXECUTOR)
                .thenAccept(this.trendingSkinCount::set);
        CompletableFuture.supplyAsync(this.usernameChangeEventRepository::countNameChanges, Main.EXECUTOR)
                .thenAccept(this.nameChangesCount::set);
    }

    /**
     * Refreshes the cached count of trending skins.
     * Called after the hourly trending-heat rebuild; avoids a per-request COUNT over ~90k+ rows.
     */
    public void refreshTrendingSkinCount() {
        this.trendingSkinCount.set(this.skinTrendingRepository.count());
    }

    /**
     * Gets the statistics for the app, with growth rates fitted over the last hour.
     *
     * @return the statistics
     */
    public StatisticsResponse getStatistics() {
        double playersPerSecond;
        double skinsPerSecond;
        synchronized (this.samples) {
            playersPerSecond = velocity(CountSample::players);
            skinsPerSecond = velocity(CountSample::skins);
        }
        return new StatisticsResponse(getTrackedPlayerCount(), getTrackedSkinCount(), getTrackedCapeCount(), playersPerSecond, skinsPerSecond);
    }

    /**
     * Least-squares slope in counts per second. A fit over the whole window keeps one bulk import
     * from dominating the rate the way a first-to-last difference would. Must hold {@code samples}.
     */
    private double velocity(ToLongFunction<CountSample> counter) {
        if (this.samples.size() < 2) {
            return 0;
        }
        long startMillis = this.samples.peekFirst().timeMillis();
        double spanSeconds = (this.samples.peekLast().timeMillis() - startMillis) / 1000.0;
        if (spanSeconds < MIN_VELOCITY_SPAN_SECONDS) {
            return 0;
        }
        double sumX = 0;
        double sumY = 0;
        double sumXY = 0;
        double sumXX = 0;
        for (CountSample sample : this.samples) {
            double x = (sample.timeMillis() - startMillis) / 1000.0;
            double y = counter.applyAsLong(sample);
            sumX += x;
            sumY += y;
            sumXY += x * y;
            sumXX += x * x;
        }
        double denominator = this.samples.size() * sumXX - sumX * sumX;
        if (denominator == 0) {
            return 0;
        }
        return Math.max(0, (this.samples.size() * sumXY - sumX * sumY) / denominator);
    }
}

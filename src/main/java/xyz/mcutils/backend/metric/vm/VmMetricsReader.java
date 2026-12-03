package xyz.mcutils.backend.metric.vm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.metric.model.VmGaugeSeries;
import xyz.mcutils.backend.metric.vm.query.MetricQueryWindow;
import xyz.mcutils.backend.metric.vm.query.Promql;
import xyz.mcutils.backend.metric.vm.query.PromqlQueryBuilder;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQuery;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQueryClient;
import xyz.mcutils.backend.metric.vm.query.VmQueryResponse;
import xyz.mcutils.backend.metric.vm.query.VmSample;
import xyz.mcutils.backend.metric.vm.query.VmTimeSeries;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Reads stored gauge series back from VictoriaMetrics, grouped by one label. Every selector is
 * restricted to the current environment so deployments sharing one instance never see each
 * other's data; callers cannot opt out of that.
 */
@Component
public class VmMetricsReader {
    private final VictoriaMetricsQueryClient victoriaMetricsQueryClient;
    private final String environment;

    public VmMetricsReader(
            VictoriaMetricsQueryClient victoriaMetricsQueryClient,
            @Value("${mc-utils.environment:development}") String environment
    ) {
        this.victoriaMetricsQueryClient = victoriaMetricsQueryClient;
        this.environment = environment;
    }

    /**
     * Aggregates the series into consecutive buckets of {@code bucket} length with the given
     * {@code _over_time} function, keyed by the value of {@code groupLabel}.
     *
     * <p>A range query stamps each result with the end of its window, so the returned points are
     * keyed by the start of their bucket instead. Both bounds are bucket starts and inclusive.
     *
     * @param filters extra exact-match labels the series must carry
     */
    public Map<String, NavigableMap<Instant, Double>> fetchBuckets(
            VmGaugeSeries series, String groupLabel, Map<String, String> filters,
            String function, Instant firstBucketStart, Instant lastBucketStart, Duration bucket
    ) {
        return fetchBuckets(overTime(series, filters, function, bucket), groupLabel, firstBucketStart, lastBucketStart, bucket);
    }

    /**
     * For every bucket, the share of the series' samples equal to {@code value}, from 0 to 1,
     * keyed like {@link #fetchBuckets}. {@code resolution} is the sampling step inside a bucket
     * and should match the interval the series is written at. A bucket with samples but no match reads 0, so every
     * bucket that has data is present.
     */
    public Map<String, NavigableMap<Instant, Double>> fetchShareBuckets(
            VmGaugeSeries series, String groupLabel, Map<String, String> filters,
            Number value, Instant firstBucketStart, Instant lastBucketStart, Duration bucket, Duration resolution
    ) {
        String promql = PromqlQueryBuilder.metric(selector(series, filters))
                .equalsBool(value)
                .overTime("avg", VictoriaMetricsQuery.formatStep(bucket), VictoriaMetricsQuery.formatStep(resolution))
                .build();
        return fetchBuckets(promql, groupLabel, firstBucketStart, lastBucketStart, bucket);
    }

    private Map<String, NavigableMap<Instant, Double>> fetchBuckets(
            String promql, String groupLabel, Instant firstBucketStart, Instant lastBucketStart, Duration bucket
    ) {
        MetricQueryWindow window = new MetricQueryWindow(firstBucketStart.plus(bucket), lastBucketStart.plus(bucket), bucket);
        VmQueryResponse response = this.victoriaMetricsQueryClient.execute(VictoriaMetricsQuery.range(promql, window));
        Map<String, NavigableMap<Instant, Double>> result = new HashMap<>();
        for (VmTimeSeries timeSeries : response.timeSeries()) {
            NavigableMap<Instant, Double> points = result.computeIfAbsent(
                    timeSeries.labels().get(groupLabel), key -> new TreeMap<>());
            for (VmSample sample : timeSeries.samples()) {
                points.put(sample.timestamp().minus(bucket), sample.value());
            }
        }
        return result;
    }

    /**
     * The most recent value within the trailing {@code window} of every series, keyed by the value
     * of {@code groupLabel}. Series without a sample in the window are absent.
     */
    public Map<String, Double> fetchLatest(
            VmGaugeSeries series, String groupLabel, Map<String, String> filters, Duration window, Instant now
    ) {
        String promql = overTime(series, filters, "last", window);
        VmQueryResponse response = this.victoriaMetricsQueryClient.execute(
                VictoriaMetricsQuery.builder().query(promql).at(now).build());
        Map<String, Double> latest = new HashMap<>();
        for (VmTimeSeries timeSeries : response.timeSeries()) {
            if (!timeSeries.samples().isEmpty()) {
                latest.put(timeSeries.labels().get(groupLabel), timeSeries.samples().getLast().value());
            }
        }
        return latest;
    }

    private String selector(VmGaugeSeries series, Map<String, String> filters) {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(MetricWriteContext.ENVIRONMENT_LABEL, this.environment);
        labels.putAll(filters);
        return Promql.selector(series.metricName(), labels);
    }

    private String overTime(VmGaugeSeries series, Map<String, String> filters, String function, Duration window) {
        return PromqlQueryBuilder.metric(selector(series, filters))
                .overTime(function, VictoriaMetricsQuery.formatStep(window))
                .build();
    }
}

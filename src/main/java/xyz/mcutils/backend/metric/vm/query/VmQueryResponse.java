package xyz.mcutils.backend.metric.vm.query;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Raw response of a VictoriaMetrics {@code /api/v1/query} or {@code /api/v1/query_range} call.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VmQueryResponse(String status, VmQueryData data, String error) {

    /**
     * Flattens the result entries into series with parsed samples, empty when there was no data.
     */
    public List<VmTimeSeries> timeSeries() {
        if (this.data == null || this.data.result() == null) {
            return List.of();
        }
        List<VmTimeSeries> series = new ArrayList<>(this.data.result().size());
        for (VmQueryResult result : this.data.result()) {
            Map<String, String> labels = result.metric() != null ? result.metric() : Map.of();
            if (result.values() != null) {
                series.add(new VmTimeSeries(labels, parseSamples(result.values())));
            } else if (result.value() != null) {
                series.add(new VmTimeSeries(labels, List.of(parseSample(result.value()))));
            } else {
                series.add(new VmTimeSeries(labels, List.of()));
            }
        }
        return Collections.unmodifiableList(series);
    }

    private static List<VmSample> parseSamples(List<?> values) {
        List<VmSample> samples = new ArrayList<>(values.size());
        for (Object row : values) {
            samples.add(parseSample(row));
        }
        return samples;
    }

    private static VmSample parseSample(Object row) {
        if (row instanceof List<?> pair && pair.size() >= 2) {
            Instant timestamp = Instant.ofEpochSecond(((Number) pair.get(0)).longValue());
            return new VmSample(timestamp, Double.parseDouble(String.valueOf(pair.get(1))));
        }
        throw new IllegalArgumentException("Expected a [timestamp, value] sample pair but got: " + row);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VmQueryData(String resultType, List<VmQueryResult> result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VmQueryResult(Map<String, String> metric, List<?> values, List<?> value) {}
}

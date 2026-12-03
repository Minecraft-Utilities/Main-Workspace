package xyz.mcutils.backend.metric.model;

import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import java.util.function.Function;

/**
 * A gauge series that reads its own value from the record it is collected from, so adding a metric
 * is one enum constant instead of a constant plus a separate write line.
 *
 * @param <T> the record the value is read from
 */
public interface ExtractedSeries<T> extends VmGaugeSeries {
    /**
     * Reads this series' value; null when the source did not report it.
     */
    Function<T, Number> extractor();

    /**
     * Writes every series of a family from one source record, skipping values it left out.
     */
    static <T> void writeAll(MetricWriteContext context, ExtractedSeries<T>[] series, T source) {
        for (ExtractedSeries<T> entry : series) {
            entry.writeValue(context, entry.extractor().apply(source));
        }
    }
}

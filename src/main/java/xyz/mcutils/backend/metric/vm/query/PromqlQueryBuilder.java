package xyz.mcutils.backend.metric.vm.query;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;

/**
 * Fluent builder for the small PromQL expressions the stored series are read with.
 */
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class PromqlQueryBuilder {
    private String expression;

    /**
     * Starts an expression on a metric name or a {@link Promql#selector} of one.
     */
    public static PromqlQueryBuilder metric(String selector) {
        return new PromqlQueryBuilder(selector);
    }

    /**
     * Wraps the expression so far in the named {@code _over_time} function over the given window,
     * e.g. {@code min} for {@code min_over_time(metric[1h])}.
     */
    public PromqlQueryBuilder overTime(String function, String window) {
        this.expression = function + "_over_time(" + this.expression + "[" + window + "])";
        return this;
    }

    /**
     * Like {@link #overTime(String, String)} but evaluates the expression as a subquery sampled
     * every {@code resolution}, e.g. {@code avg_over_time(expr[1h:30s])}. Needed for computed
     * expressions, which otherwise are sampled once per query step.
     */
    public PromqlQueryBuilder overTime(String function, String window, String resolution) {
        return overTime(function, window + ":" + resolution);
    }

    /**
     * Turns the expression so far into a 0/1 series that is 1 where it equals {@code value}, e.g.
     * {@code (metric == bool 0)}. Wrapped by {@link #overTime}, its average is the share of samples
     * that matched.
     */
    public PromqlQueryBuilder equalsBool(Number value) {
        this.expression = "(" + this.expression + " == bool " + value + ")";
        return this;
    }

    /**
     * The finished PromQL expression.
     */
    public String build() {
        return this.expression;
    }
}

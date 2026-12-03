package xyz.mcutils.backend.metric.vm.query;

import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Duration;
import java.time.Instant;

/**
 * One query against VictoriaMetrics, either an instant lookup or a ranged series query.
 */
@Getter
@Accessors(fluent = true)
public final class VictoriaMetricsQuery {
    private final String promql;
    private final Instant from;
    private final Instant to;
    private final Duration step;
    private final Instant at;

    private VictoriaMetricsQuery(String promql, Instant from, Instant to, Duration step, Instant at) {
        this.promql = promql;
        this.from = from;
        this.to = to;
        this.step = step;
        this.at = at;
    }

    /**
     * Starts building a query.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Wraps a PromQL expression in a range query over {@code window}.
     */
    public static VictoriaMetricsQuery range(String promql, MetricQueryWindow window) {
        return builder()
                .query(promql)
                .from(window.from())
                .to(window.to())
                .step(window.step())
                .build();
    }

    public boolean isRange() {
        return this.from != null;
    }

    /**
     * The step as VictoriaMetrics expects it: whole hours or minutes when possible, seconds otherwise.
     */
    public String stepParam() {
        return formatStep(this.step);
    }

    /**
     * Formats a duration as a PromQL duration or step: whole hours or minutes when possible,
     * seconds otherwise.
     */
    public static String formatStep(Duration duration) {
        long seconds = duration.getSeconds();
        if (seconds >= 3600 && seconds % 3600 == 0) {
            return (seconds / 3600) + "h";
        }
        if (seconds >= 60 && seconds % 60 == 0) {
            return (seconds / 60) + "m";
        }
        return seconds + "s";
    }

    /**
     * Builds a query from an expression, a time range and a step, validating the combination when built.
     */
    public static final class Builder {
        private String promql;
        private Instant from;
        private Instant to;
        private Duration step;
        private Instant at;

        /**
         * Sets the PromQL expression.
         */
        public Builder query(String promql) {
            this.promql = promql;
            return this;
        }

        /**
         * Start of a range query.
         */
        public Builder from(Instant from) {
            this.from = from;
            return this;
        }

        /**
         * End of a range query.
         */
        public Builder to(Instant to) {
            this.to = to;
            return this;
        }

        /**
         * Resolution of a range query.
         */
        public Builder step(Duration step) {
            this.step = step;
            return this;
        }

        /**
         * Evaluation instant for an instant query; defaults to now.
         */
        public Builder at(Instant at) {
            this.at = at;
            return this;
        }

        /**
         * Validates the combination and produces the query.
         */
        public VictoriaMetricsQuery build() {
            if (this.promql == null || this.promql.isBlank()) {
                throw new IllegalArgumentException("Query requires promql");
            }
            if ((this.from != null) != (this.to != null)) {
                throw new IllegalArgumentException("Range queries require both from and to");
            }
            if (this.from == null) {
                return new VictoriaMetricsQuery(this.promql, null, null, null, this.at != null ? this.at : Instant.now());
            }
            if (this.step == null || this.step.isZero() || this.step.isNegative()) {
                throw new IllegalArgumentException("Range queries require a positive step");
            }
            if (!this.from.isBefore(this.to)) {
                throw new IllegalArgumentException("from must be before to");
            }
            return new VictoriaMetricsQuery(this.promql, this.from, this.to, this.step, null);
        }
    }
}

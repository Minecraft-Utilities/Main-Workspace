package xyz.mcutils.backend.metric.vm.query;

import java.time.Duration;
import java.time.Instant;

public record MetricQueryWindow(Instant from, Instant to, Duration step) {}

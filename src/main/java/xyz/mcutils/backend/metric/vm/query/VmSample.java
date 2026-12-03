package xyz.mcutils.backend.metric.vm.query;

import java.time.Instant;

public record VmSample(Instant timestamp, double value) {}

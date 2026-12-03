package xyz.mcutils.backend.model.dto.response;

import java.time.Instant;
import java.util.List;

/**
 * The response for the status endpoint.
 *
 * @param updatedAt when this snapshot was read from VictoriaMetrics
 * @param services  the probed services
 */
public record MojangStatusResponse(Instant updatedAt, List<ServiceStatus> services) {}

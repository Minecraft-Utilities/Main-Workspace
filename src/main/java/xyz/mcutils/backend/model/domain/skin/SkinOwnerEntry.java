package xyz.mcutils.backend.model.domain.skin;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * One owner in a skin's paginated owners list.
 *
 * @param uuid      the player's UUID
 * @param username  the player's current username
 * @param firstSeen when the player was first seen with the skin
 */
public record SkinOwnerEntry(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID uuid,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant firstSeen
) {}

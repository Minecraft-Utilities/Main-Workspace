package xyz.mcutils.backend.model.dto.request;

import jakarta.validation.constraints.NotBlank;

public record PlayerViewRequest(@NotBlank String playerQuery, @NotBlank String turnstileToken) {}

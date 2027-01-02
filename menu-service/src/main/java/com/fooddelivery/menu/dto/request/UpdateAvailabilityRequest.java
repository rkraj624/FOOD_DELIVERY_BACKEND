package com.fooddelivery.menu.dto.request;

import jakarta.validation.constraints.NotNull;

public record UpdateAvailabilityRequest(
        @NotNull(message = "available flag is required")
        Boolean available
) {
}

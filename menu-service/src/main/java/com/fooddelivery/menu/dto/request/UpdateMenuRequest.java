package com.fooddelivery.menu.dto.request;

import com.fooddelivery.menu.enums.MenuStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateMenuRequest(
        @NotBlank(message = "Menu name is required")
        @Size(max = 150, message = "Menu name must not exceed 150 characters")
        String name,

        @Size(max = 1000, message = "Description must not exceed 1000 characters")
        String description,

        @NotNull(message = "Menu status is required")
        MenuStatus status
) {
}

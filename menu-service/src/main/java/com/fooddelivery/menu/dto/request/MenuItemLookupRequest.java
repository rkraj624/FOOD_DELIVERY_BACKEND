package com.fooddelivery.menu.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record MenuItemLookupRequest(
        @NotEmpty @Size(max = 100) List<UUID> itemIds
) {
}

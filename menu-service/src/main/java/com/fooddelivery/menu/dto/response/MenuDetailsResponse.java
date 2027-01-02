package com.fooddelivery.menu.dto.response;

import com.fooddelivery.menu.enums.MenuStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MenuDetailsResponse(
        UUID id,
        UUID restaurantId,
        String name,
        String description,
        MenuStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<CategoryWithItemsResponse> categories
) {
    public record CategoryWithItemsResponse(
            UUID id,
            UUID menuId,
            String name,
            String description,
            int displayOrder,
            boolean active,
            List<MenuItemResponse> items
    ) {
    }
}

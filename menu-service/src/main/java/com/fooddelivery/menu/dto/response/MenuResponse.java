package com.fooddelivery.menu.dto.response;

import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.enums.MenuStatus;

import java.time.Instant;
import java.util.UUID;

public record MenuResponse(
        UUID id,
        UUID restaurantId,
        String name,
        String description,
        MenuStatus status,
        Instant createdAt,
        Instant updatedAt
) {
    public static MenuResponse from(Menu menu) {
        return new MenuResponse(
                menu.getId(),
                menu.getRestaurantId(),
                menu.getName(),
                menu.getDescription(),
                menu.getStatus(),
                menu.getCreatedAt(),
                menu.getUpdatedAt()
        );
    }
}

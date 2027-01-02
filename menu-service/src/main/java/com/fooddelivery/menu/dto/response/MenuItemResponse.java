package com.fooddelivery.menu.dto.response;

import com.fooddelivery.menu.entity.MenuItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MenuItemResponse(
        UUID id,
        UUID categoryId,
        UUID restaurantId,
        String name,
        String description,
        BigDecimal price,
        String imageUrl,
        boolean isVegetarian,
        boolean isAvailable,
        boolean active,
        int displayOrder,
        Instant createdAt,
        Instant updatedAt
) {
    public static MenuItemResponse from(MenuItem item) {
        return new MenuItemResponse(
                item.getId(),
                item.getCategory().getId(),
                item.getRestaurantId(),
                item.getName(),
                item.getDescription(),
                item.getPrice(),
                item.getImageUrl(),
                item.isVegetarian(),
                item.isAvailable(),
                item.isActive(),
                item.getDisplayOrder(),
                item.getCreatedAt(),
                item.getUpdatedAt()
        );
    }
}

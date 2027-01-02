package com.fooddelivery.menu.dto.response;

import com.fooddelivery.menu.entity.MenuCategory;

import java.time.Instant;
import java.util.UUID;

public record CategoryResponse(
        UUID id,
        UUID menuId,
        String name,
        String description,
        int displayOrder,
        boolean active,
        Instant createdAt,
        Instant updatedAt
) {
    public static CategoryResponse from(MenuCategory category) {
        return new CategoryResponse(
                category.getId(),
                category.getMenu().getId(),
                category.getName(),
                category.getDescription(),
                category.getDisplayOrder(),
                category.isActive(),
                category.getCreatedAt(),
                category.getUpdatedAt()
        );
    }
}

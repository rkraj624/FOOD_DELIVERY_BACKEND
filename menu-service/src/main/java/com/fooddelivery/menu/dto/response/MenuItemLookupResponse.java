package com.fooddelivery.menu.dto.response;

import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record MenuItemLookupResponse(
        UUID itemId,
        UUID restaurantId,
        String name,
        BigDecimal currentPrice,
        boolean available,
        boolean active
) {
    public static MenuItemLookupResponse from(MenuItem item) {
        boolean isPublishedAndActive = item.isActive()
                && item.getCategory().isActive()
                && item.getCategory().getMenu().getStatus() == MenuStatus.PUBLISHED;
        return new MenuItemLookupResponse(
                item.getId(),
                item.getRestaurantId(),
                item.getName(),
                item.getPrice(),
                item.isAvailable() && isPublishedAndActive,
                isPublishedAndActive
        );
    }
}

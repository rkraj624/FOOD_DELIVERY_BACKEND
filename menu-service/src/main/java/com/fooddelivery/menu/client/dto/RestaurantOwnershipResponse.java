package com.fooddelivery.menu.client.dto;

import java.util.UUID;

public record RestaurantOwnershipResponse(
        UUID restaurantId,
        UUID ownerId,
        boolean exists
) {
}

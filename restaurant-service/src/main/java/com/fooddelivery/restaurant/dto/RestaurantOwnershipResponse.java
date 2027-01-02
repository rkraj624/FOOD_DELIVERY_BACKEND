package com.fooddelivery.restaurant.dto;

import java.util.UUID;

public record RestaurantOwnershipResponse(
		UUID restaurantId,
		UUID ownerId,
		boolean exists) {
}

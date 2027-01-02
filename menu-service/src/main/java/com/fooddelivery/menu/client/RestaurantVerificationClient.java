package com.fooddelivery.menu.client;

import com.fooddelivery.menu.client.dto.RestaurantOwnershipResponse;

import java.util.UUID;

public interface RestaurantVerificationClient {
    RestaurantOwnershipResponse getRestaurantOwnership(UUID restaurantId);
}

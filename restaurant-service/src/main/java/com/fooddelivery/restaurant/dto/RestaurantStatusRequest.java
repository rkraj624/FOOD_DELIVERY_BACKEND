package com.fooddelivery.restaurant.dto;

import com.fooddelivery.restaurant.enums.RestaurantStatus;
import jakarta.validation.constraints.NotNull;

public record RestaurantStatusRequest(@NotNull RestaurantStatus restaurantStatus) {
}

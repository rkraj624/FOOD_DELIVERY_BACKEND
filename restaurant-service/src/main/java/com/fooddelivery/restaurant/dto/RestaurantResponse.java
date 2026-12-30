package com.fooddelivery.restaurant.dto;

import com.fooddelivery.restaurant.enums.RestaurantStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

public record RestaurantResponse(
		UUID id,
		String name,
		String description,
		UUID ownerId,
		String email,
		String phone,
		String address,
		String city,
		String state,
		String postalCode,
		BigDecimal latitude,
		BigDecimal longitude,
		LocalTime openingTime,
		LocalTime closingTime,
		RestaurantStatus restaurantStatus,
		Instant createdAt,
		Instant updatedAt) {
}

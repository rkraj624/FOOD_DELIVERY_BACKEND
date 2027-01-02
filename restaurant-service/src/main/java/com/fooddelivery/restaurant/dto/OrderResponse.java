package com.fooddelivery.restaurant.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fooddelivery.restaurant.enums.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderResponse(
		UUID id,
		UUID restaurantId,
		UUID userId,
		OrderStatus status,
		BigDecimal totalAmount,
		String rejectionReason,
		Instant createdAt,
		Instant updatedAt) {
}

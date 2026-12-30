package com.fooddelivery.restaurant.dto;

import com.fooddelivery.restaurant.enums.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
		UUID id,
		UUID restaurantId,
		UUID customerId,
		OrderStatus status,
		BigDecimal totalAmount,
		String rejectionReason,
		Instant createdAt,
		Instant updatedAt) {
}

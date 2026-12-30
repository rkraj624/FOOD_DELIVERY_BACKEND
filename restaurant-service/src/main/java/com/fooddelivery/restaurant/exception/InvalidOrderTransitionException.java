package com.fooddelivery.restaurant.exception;

import java.util.UUID;

public class InvalidOrderTransitionException extends RuntimeException {

	public InvalidOrderTransitionException(UUID orderId, String message) {
		super("Invalid order transition for " + orderId + ": " + message);
	}
}

package com.fooddelivery.restaurant.exception;

public class OrderServiceUnavailableException extends RuntimeException {

	public OrderServiceUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}
}

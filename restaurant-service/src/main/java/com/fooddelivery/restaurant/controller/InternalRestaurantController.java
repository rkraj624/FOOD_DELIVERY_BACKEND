package com.fooddelivery.restaurant.controller;

import com.fooddelivery.restaurant.dto.RestaurantOwnershipResponse;
import com.fooddelivery.restaurant.service.RestaurantService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Internal service-to-service endpoint used by menu-service to verify ownership.
 * Blocked externally at the API Gateway.
 */
@Hidden
@RestController
@RequestMapping("/internal/restaurants")
public class InternalRestaurantController {

	private final RestaurantService restaurantService;

	public InternalRestaurantController(RestaurantService restaurantService) {
		this.restaurantService = restaurantService;
	}

	@GetMapping("/{restaurantId}/owner")
	public RestaurantOwnershipResponse getOwner(@PathVariable UUID restaurantId) {
		return restaurantService.getOwnership(restaurantId);
	}
}

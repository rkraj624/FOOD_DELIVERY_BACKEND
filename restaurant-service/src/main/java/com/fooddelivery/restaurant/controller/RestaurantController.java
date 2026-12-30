package com.fooddelivery.restaurant.controller;

import com.fooddelivery.restaurant.dto.OrderResponse;
import com.fooddelivery.restaurant.dto.RejectOrderRequest;
import com.fooddelivery.restaurant.dto.RestaurantRequest;
import com.fooddelivery.restaurant.dto.RestaurantResponse;
import com.fooddelivery.restaurant.dto.RestaurantStatusRequest;
import com.fooddelivery.restaurant.service.RestaurantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/restaurants")
@Tag(name = "Restaurants", description = "Restaurant registration and order management")
public class RestaurantController {

	private final RestaurantService restaurantService;

	public RestaurantController(RestaurantService restaurantService) {
		this.restaurantService = restaurantService;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(summary = "Register a restaurant", description = "Creates a restaurant with ACTIVE status.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
					description = "Restaurant details",
					content = @Content(mediaType = "application/json", schema = @Schema(implementation = RestaurantRequest.class),
							examples = @ExampleObject(value = "{\"name\":\"Northside Kitchen\",\"description\":\"Seasonal neighborhood food\",\"ownerId\":\"11111111-1111-4111-8111-111111111111\",\"email\":\"hello@example.com\",\"phone\":\"+1 555 555 5555\",\"address\":\"10 Main Street\",\"city\":\"Springfield\",\"state\":\"IL\",\"postalCode\":\"62701\",\"latitude\":39.8017,\"longitude\":-89.6436,\"openingTime\":\"09:00:00\",\"closingTime\":\"22:00:00\"}"))))
	@ApiResponse(responseCode = "201", description = "Restaurant registered",
			content = @Content(schema = @Schema(implementation = RestaurantResponse.class),
					examples = @ExampleObject(value = "{\"id\":\"22222222-2222-4222-8222-222222222222\",\"name\":\"Northside Kitchen\",\"ownerId\":\"11111111-1111-4111-8111-111111111111\",\"email\":\"hello@example.com\",\"phone\":\"+1 555 555 5555\",\"address\":\"10 Main Street\",\"city\":\"Springfield\",\"state\":\"IL\",\"postalCode\":\"62701\",\"openingTime\":\"09:00:00\",\"closingTime\":\"22:00:00\",\"restaurantStatus\":\"ACTIVE\",\"createdAt\":\"2026-01-01T10:00:00Z\",\"updatedAt\":\"2026-01-01T10:00:00Z\"}")))
	@ApiResponse(responseCode = "400", description = "Request validation failed",
			content = @Content(schema = @Schema(implementation = com.fooddelivery.restaurant.exception.ApiError.class)))
	@ApiResponse(responseCode = "409", description = "Email is already registered")
	public RestaurantResponse register(@Valid @RequestBody RestaurantRequest request) {
		return restaurantService.register(request);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Get a restaurant by ID")
	@ApiResponse(responseCode = "200", description = "Restaurant found",
			content = @Content(schema = @Schema(implementation = RestaurantResponse.class)))
	@ApiResponse(responseCode = "404", description = "Restaurant not found")
	public RestaurantResponse getById(@PathVariable UUID id) {
		return restaurantService.getById(id);
	}

	@GetMapping
	@Operation(summary = "List restaurants", description = "Returns non-deleted restaurants in a pageable result.")
	@ApiResponse(responseCode = "200", description = "Page of restaurants")
	public Page<RestaurantResponse> getAll(
			@ParameterObject @PageableDefault(size = 20, sort = "name") Pageable pageable) {
		return restaurantService.getAll(pageable);
	}

	@PutMapping("/{id}")
	@Operation(summary = "Update restaurant details", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
			description = "Replacement restaurant details",
			content = @Content(mediaType = "application/json", schema = @Schema(implementation = RestaurantRequest.class),
					examples = @ExampleObject(value = "{\"name\":\"Northside Kitchen\",\"description\":\"Updated description\",\"ownerId\":\"11111111-1111-4111-8111-111111111111\",\"email\":\"hello@example.com\",\"phone\":\"+1 555 555 5555\",\"address\":\"10 Main Street\",\"city\":\"Springfield\",\"state\":\"IL\",\"postalCode\":\"62701\",\"openingTime\":\"09:00:00\",\"closingTime\":\"22:00:00\"}"))))
	@ApiResponse(responseCode = "200", description = "Restaurant updated",
			content = @Content(schema = @Schema(implementation = RestaurantResponse.class)))
	@ApiResponse(responseCode = "400", description = "Request validation failed",
			content = @Content(schema = @Schema(implementation = com.fooddelivery.restaurant.exception.ApiError.class)))
	@ApiResponse(responseCode = "404", description = "Restaurant not found")
	@ApiResponse(responseCode = "409", description = "Email is already registered")
	public RestaurantResponse update(@PathVariable UUID id, @Valid @RequestBody RestaurantRequest request) {
		return restaurantService.update(id, request);
	}

	@PatchMapping("/{id}/status")
	@Operation(summary = "Activate or deactivate a restaurant", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
			description = "Set restaurant status to ACTIVE or INACTIVE",
			content = @Content(mediaType = "application/json", schema = @Schema(implementation = RestaurantStatusRequest.class),
					examples = @ExampleObject(value = "{\"restaurantStatus\":\"INACTIVE\"}"))))
	@ApiResponse(responseCode = "200", description = "Restaurant status updated",
			content = @Content(schema = @Schema(implementation = RestaurantResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid restaurant status or request validation failed",
			content = @Content(schema = @Schema(implementation = com.fooddelivery.restaurant.exception.ApiError.class)))
	@ApiResponse(responseCode = "404", description = "Restaurant not found")
	public RestaurantResponse updateStatus(@PathVariable UUID id, @Valid @RequestBody RestaurantStatusRequest request) {
		return restaurantService.updateStatus(id, request.restaurantStatus());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(summary = "Soft-delete a restaurant")
	@ApiResponse(responseCode = "204", description = "Restaurant soft-deleted")
	@ApiResponse(responseCode = "404", description = "Restaurant not found")
	public void delete(@PathVariable UUID id) {
		restaurantService.delete(id);
	}

	@GetMapping("/{id}/orders")
	@Operation(summary = "Get incoming restaurant orders")
	@ApiResponse(responseCode = "200", description = "Incoming orders")
	@ApiResponse(responseCode = "404", description = "Restaurant not found")
	@ApiResponse(responseCode = "503", description = "OrderService is unavailable")
	public List<OrderResponse> getIncomingOrders(@PathVariable UUID id) {
		return restaurantService.getIncomingOrders(id);
	}

	@PatchMapping("/{id}/orders/{orderId}/accept")
	@Operation(summary = "Accept an incoming order")
	@ApiResponse(responseCode = "200", description = "Order accepted")
	@ApiResponse(responseCode = "409", description = "Order status transition is invalid")
	@ApiResponse(responseCode = "503", description = "OrderService is unavailable")
	public OrderResponse acceptOrder(@PathVariable UUID id, @PathVariable UUID orderId) {
		return restaurantService.acceptOrder(id, orderId);
	}

	@PatchMapping("/{id}/orders/{orderId}/reject")
	@Operation(summary = "Reject an incoming order", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
			description = "Reason for rejecting the order",
			content = @Content(mediaType = "application/json", schema = @Schema(implementation = RejectOrderRequest.class),
					examples = @ExampleObject(value = "{\"reason\":\"Item unavailable\"}"))))
	@ApiResponse(responseCode = "200", description = "Order rejected",
			content = @Content(schema = @Schema(implementation = OrderResponse.class),
					examples = @ExampleObject(value = "{\"id\":\"33333333-3333-4333-8333-333333333333\",\"restaurantId\":\"22222222-2222-4222-8222-222222222222\",\"customerId\":\"44444444-4444-4444-8444-444444444444\",\"status\":\"REJECTED\",\"totalAmount\":25.00,\"rejectionReason\":\"Item unavailable\"}")))
	@ApiResponse(responseCode = "400", description = "Rejection reason is required",
			content = @Content(schema = @Schema(implementation = com.fooddelivery.restaurant.exception.ApiError.class)))
	@ApiResponse(responseCode = "409", description = "Order status transition is invalid")
	@ApiResponse(responseCode = "503", description = "OrderService is unavailable")
	public OrderResponse rejectOrder(@PathVariable UUID id, @PathVariable UUID orderId,
			@Valid @RequestBody RejectOrderRequest request) {
		return restaurantService.rejectOrder(id, orderId, request.reason());
	}

	@PatchMapping("/{id}/orders/{orderId}/preparing")
	@Operation(summary = "Mark an order as preparing")
	@ApiResponse(responseCode = "200", description = "Order marked as preparing")
	@ApiResponse(responseCode = "409", description = "Order status transition is invalid")
	@ApiResponse(responseCode = "503", description = "OrderService is unavailable")
	public OrderResponse markPreparing(@PathVariable UUID id, @PathVariable UUID orderId) {
		return restaurantService.markPreparing(id, orderId);
	}

	@PatchMapping("/{id}/orders/{orderId}/ready")
	@Operation(summary = "Mark an order ready for pickup")
	@ApiResponse(responseCode = "200", description = "Order is ready for pickup")
	@ApiResponse(responseCode = "409", description = "Order status transition is invalid")
	@ApiResponse(responseCode = "503", description = "OrderService is unavailable")
	public OrderResponse markReady(@PathVariable UUID id, @PathVariable UUID orderId) {
		return restaurantService.markReady(id, orderId);
	}
}

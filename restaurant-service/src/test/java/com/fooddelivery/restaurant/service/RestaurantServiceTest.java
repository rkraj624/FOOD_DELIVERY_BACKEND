package com.fooddelivery.restaurant.service;

import com.fooddelivery.restaurant.client.OrderServiceClient;
import com.fooddelivery.restaurant.dto.OrderResponse;
import com.fooddelivery.restaurant.dto.RestaurantRequest;
import com.fooddelivery.restaurant.dto.RestaurantResponse;
import com.fooddelivery.restaurant.entity.Restaurant;
import com.fooddelivery.restaurant.enums.OrderStatus;
import com.fooddelivery.restaurant.enums.RestaurantStatus;
import com.fooddelivery.restaurant.exception.InvalidOrderTransitionException;
import com.fooddelivery.restaurant.exception.ResourceConflictException;
import com.fooddelivery.restaurant.exception.RestaurantNotFoundException;
import com.fooddelivery.restaurant.repository.RestaurantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RestaurantServiceTest {

	@Mock
	private RestaurantRepository restaurantRepository;

	@Mock
	private OrderServiceClient orderServiceClient;

	@InjectMocks
	private RestaurantService restaurantService;

	private UUID restaurantId;
	private UUID orderId;
	private Restaurant restaurant;

	@BeforeEach
	void setUp() {
		restaurantId = UUID.randomUUID();
		orderId = UUID.randomUUID();
		restaurant = restaurant(restaurantId);
	}

	@Test
	void registersRestaurantAsActive() {
		when(restaurantRepository.existsByEmailAndDeletedAtIsNull("food@example.com")).thenReturn(false);
		when(restaurantRepository.saveAndFlush(any(Restaurant.class))).thenAnswer(invocation -> {
			Restaurant saved = invocation.getArgument(0);
			saved.setId(restaurantId);
			saved.setCreatedAt(Instant.now());
			saved.setUpdatedAt(Instant.now());
			return saved;
		});

		RestaurantResponse result = restaurantService.register(request("food@example.com"));

		assertEquals(restaurantId, result.id());
		assertEquals(RestaurantStatus.ACTIVE, result.restaurantStatus());
		verify(restaurantRepository).saveAndFlush(any(Restaurant.class));
	}

	@Test
	void rejectsDuplicateRestaurantEmail() {
		when(restaurantRepository.existsByEmailAndDeletedAtIsNull("food@example.com")).thenReturn(true);

		assertThrows(ResourceConflictException.class, () -> restaurantService.register(request("food@example.com")));
		verify(restaurantRepository, never()).save(any(Restaurant.class));
	}

	@Test
	void getsRestaurantById() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));

		assertEquals(restaurantId, restaurantService.getById(restaurantId).id());
	}

	@Test
	void throwsWhenRestaurantDoesNotExist() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.empty());

		assertThrows(RestaurantNotFoundException.class, () -> restaurantService.getById(restaurantId));
	}

	@Test
	void updatesRestaurantDetails() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(restaurantRepository.saveAndFlush(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

		RestaurantResponse result = restaurantService.update(restaurantId, request("food@example.com"));

		assertEquals("Updated Cafe", result.name());
	}

	@Test
	void changesRestaurantStatus() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

		RestaurantResponse result = restaurantService.updateStatus(restaurantId, RestaurantStatus.INACTIVE);

		assertEquals(RestaurantStatus.INACTIVE, result.restaurantStatus());
	}

	@Test
	void softDeletesRestaurant() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(invocation -> invocation.getArgument(0));

		restaurantService.delete(restaurantId);

		assertNotNull(restaurant.getDeletedAt());
		verify(restaurantRepository).save(restaurant);
	}

	@Test
	void acceptsOrderThroughOrderService() {
		OrderResponse order = order(OrderStatus.RESTAURANT_ACCEPTED);
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(orderServiceClient.acceptOrder(restaurantId, orderId)).thenReturn(order);

		assertEquals(OrderStatus.RESTAURANT_ACCEPTED, restaurantService.acceptOrder(restaurantId, orderId).status());
	}

	@Test
	void rejectsOrderThroughOrderService() {
		OrderResponse order = order(OrderStatus.REJECTED);
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(orderServiceClient.rejectOrder(restaurantId, orderId, "Unavailable")).thenReturn(order);

		assertEquals(OrderStatus.REJECTED,
				restaurantService.rejectOrder(restaurantId, orderId, "Unavailable").status());
	}

	@Test
	void rejectsInvalidOrderTransitionResult() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		when(orderServiceClient.acceptOrder(restaurantId, orderId)).thenReturn(order(OrderStatus.CONFIRMED));

		assertThrows(InvalidOrderTransitionException.class,
				() -> restaurantService.acceptOrder(restaurantId, orderId));
	}

	@Test
	void returnsOwnershipMetadataForExistingAndMissingRestaurant() {
		when(restaurantRepository.findByIdAndDeletedAtIsNull(restaurantId)).thenReturn(Optional.of(restaurant));
		var found = restaurantService.getOwnership(restaurantId);
		assertEquals(restaurantId, found.restaurantId());
		assertEquals(restaurant.getOwnerId(), found.ownerId());
		assertEquals(true, found.exists());

		UUID missingId = UUID.randomUUID();
		when(restaurantRepository.findByIdAndDeletedAtIsNull(missingId)).thenReturn(Optional.empty());
		var missing = restaurantService.getOwnership(missingId);
		assertEquals(missingId, missing.restaurantId());
		assertEquals(null, missing.ownerId());
		assertEquals(false, missing.exists());
	}

	private RestaurantRequest request(String email) {
		return new RestaurantRequest(
				"Updated Cafe", "Neighborhood cafe", UUID.randomUUID(), email, "+1 555 555 5555",
				"1 Main Street", "Springfield", "State", "12345",
				new BigDecimal("12.3456789"), new BigDecimal("-12.3456789"),
				LocalTime.of(9, 0), LocalTime.of(22, 0));
	}

	private Restaurant restaurant(UUID id) {
		Restaurant value = new Restaurant();
		value.setId(id);
		value.setName("Cafe");
		value.setOwnerId(UUID.randomUUID());
		value.setEmail("food@example.com");
		value.setPhone("+1 555 555 5555");
		value.setAddress("1 Main Street");
		value.setCity("Springfield");
		value.setState("State");
		value.setPostalCode("12345");
		value.setOpeningTime(LocalTime.of(9, 0));
		value.setClosingTime(LocalTime.of(22, 0));
		value.setRestaurantStatus(RestaurantStatus.ACTIVE);
		value.setCreatedAt(Instant.now());
		value.setUpdatedAt(Instant.now());
		return value;
	}

	private OrderResponse order(OrderStatus status) {
		return new OrderResponse(orderId, restaurantId, UUID.randomUUID(), status,
				new BigDecimal("25.00"), null, Instant.now(), Instant.now());
	}
}

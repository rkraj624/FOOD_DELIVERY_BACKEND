package com.fooddelivery.restaurant.service;

import com.fooddelivery.restaurant.client.OrderServiceClient;
import com.fooddelivery.restaurant.dto.OrderResponse;
import com.fooddelivery.restaurant.dto.RestaurantOwnershipResponse;
import com.fooddelivery.restaurant.dto.RestaurantRequest;
import com.fooddelivery.restaurant.dto.RestaurantResponse;
import com.fooddelivery.restaurant.entity.Restaurant;
import com.fooddelivery.restaurant.enums.OrderStatus;
import com.fooddelivery.restaurant.enums.RestaurantStatus;
import com.fooddelivery.restaurant.exception.InvalidOrderTransitionException;
import com.fooddelivery.restaurant.exception.ResourceConflictException;
import com.fooddelivery.restaurant.exception.RestaurantNotFoundException;
import com.fooddelivery.restaurant.repository.RestaurantRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RestaurantService {

	private final RestaurantRepository restaurantRepository;
	private final OrderServiceClient orderServiceClient;

	public RestaurantService(RestaurantRepository restaurantRepository, OrderServiceClient orderServiceClient) {
		this.restaurantRepository = restaurantRepository;
		this.orderServiceClient = orderServiceClient;
	}

	@Transactional
	public RestaurantResponse register(RestaurantRequest request) {
		String email = request.email().trim();
		if (restaurantRepository.existsByEmailAndDeletedAtIsNull(email)) {
			throw new ResourceConflictException("A restaurant with this email already exists");
		}
		Restaurant restaurant = new Restaurant();
		copyRequest(request, restaurant);
		restaurant.setRestaurantStatus(RestaurantStatus.ACTIVE);
		return saveRestaurant(restaurant);
	}

	@Transactional(readOnly = true)
	public RestaurantResponse getById(UUID id) {
		return toResponse(findRestaurant(id));
	}

	@Transactional(readOnly = true)
	public Page<RestaurantResponse> getAll(Pageable pageable) {
		return restaurantRepository.findAllByDeletedAtIsNull(pageable).map(this::toResponse);
	}

	@Transactional
	public RestaurantResponse update(UUID id, RestaurantRequest request) {
		Restaurant restaurant = findRestaurant(id);
		String email = request.email().trim();
		if (!restaurant.getEmail().equalsIgnoreCase(email)
				&& restaurantRepository.existsByEmailAndDeletedAtIsNull(email)) {
			throw new ResourceConflictException("A restaurant with this email already exists");
		}
		copyRequest(request, restaurant);
		return saveRestaurant(restaurant);
	}

	@Transactional
	public RestaurantResponse updateStatus(UUID id, RestaurantStatus status) {
		if (status == RestaurantStatus.SUSPENDED) {
			throw new IllegalArgumentException("Status can only be changed to ACTIVE or INACTIVE");
		}
		Restaurant restaurant = findRestaurant(id);
		restaurant.setRestaurantStatus(status);
		return toResponse(restaurantRepository.save(restaurant));
	}

	@Transactional
	public void delete(UUID id) {
		Restaurant restaurant = findRestaurant(id);
		restaurant.setDeletedAt(Instant.now());
		restaurantRepository.save(restaurant);
	}

	@Transactional(readOnly = true)
	public List<OrderResponse> getIncomingOrders(UUID restaurantId) {
		requireActiveRestaurant(restaurantId);
		return orderServiceClient.getIncomingOrders(restaurantId);
	}

	@Transactional(readOnly = true)
	public RestaurantOwnershipResponse getOwnership(UUID id) {
		return restaurantRepository.findByIdAndDeletedAtIsNull(id)
				.map(restaurant -> new RestaurantOwnershipResponse(restaurant.getId(), restaurant.getOwnerId(), true))
				.orElseGet(() -> new RestaurantOwnershipResponse(id, null, false));
	}

	@Transactional(readOnly = true)
	public OrderResponse acceptOrder(UUID restaurantId, UUID orderId) {
		requireActiveRestaurant(restaurantId);
		return requireStatus(orderId, orderServiceClient.acceptOrder(restaurantId, orderId), OrderStatus.RESTAURANT_ACCEPTED);
	}

	@Transactional(readOnly = true)
	public OrderResponse rejectOrder(UUID restaurantId, UUID orderId, String reason) {
		requireActiveRestaurant(restaurantId);
		return requireStatus(orderId, orderServiceClient.rejectOrder(restaurantId, orderId, reason), OrderStatus.REJECTED);
	}

	@Transactional(readOnly = true)
	public OrderResponse markPreparing(UUID restaurantId, UUID orderId) {
		requireActiveRestaurant(restaurantId);
		return requireStatus(orderId, orderServiceClient.markPreparing(restaurantId, orderId), OrderStatus.FOOD_PREPARING);
	}

	@Transactional(readOnly = true)
	public OrderResponse markReady(UUID restaurantId, UUID orderId) {
		requireActiveRestaurant(restaurantId);
		return requireStatus(orderId, orderServiceClient.markReady(restaurantId, orderId), OrderStatus.READY_FOR_PICKUP);
	}

	private Restaurant requireActiveRestaurant(UUID id) {
		Restaurant restaurant = findRestaurant(id);
		if (restaurant.getRestaurantStatus() != RestaurantStatus.ACTIVE) {
			throw new ResourceConflictException("Restaurant must be ACTIVE to manage orders");
		}
		return restaurant;
	}

	private Restaurant findRestaurant(UUID id) {
		return restaurantRepository.findByIdAndDeletedAtIsNull(id)
				.orElseThrow(() -> new RestaurantNotFoundException(id));
	}

	private OrderResponse requireStatus(UUID orderId, OrderResponse order, OrderStatus expectedStatus) {
		if (order == null || order.status() != expectedStatus) {
			throw new InvalidOrderTransitionException(orderId, "expected resulting status " + expectedStatus);
		}
		return order;
	}

	private void copyRequest(RestaurantRequest request, Restaurant restaurant) {
		restaurant.setName(request.name().trim());
		restaurant.setDescription(request.description());
		restaurant.setOwnerId(request.ownerId());
		restaurant.setEmail(request.email().trim());
		restaurant.setPhone(request.phone().trim());
		restaurant.setAddress(request.address().trim());
		restaurant.setCity(request.city().trim());
		restaurant.setState(request.state().trim());
		restaurant.setPostalCode(request.postalCode().trim());
		restaurant.setLatitude(request.latitude());
		restaurant.setLongitude(request.longitude());
		restaurant.setOpeningTime(request.openingTime());
		restaurant.setClosingTime(request.closingTime());
	}

	private RestaurantResponse toResponse(Restaurant restaurant) {
		return new RestaurantResponse(
				restaurant.getId(), restaurant.getName(), restaurant.getDescription(), restaurant.getOwnerId(),
				restaurant.getEmail(), restaurant.getPhone(), restaurant.getAddress(), restaurant.getCity(),
				restaurant.getState(), restaurant.getPostalCode(), restaurant.getLatitude(), restaurant.getLongitude(),
				restaurant.getOpeningTime(), restaurant.getClosingTime(), restaurant.getRestaurantStatus(),
				restaurant.getCreatedAt(), restaurant.getUpdatedAt());
	}

	private RestaurantResponse saveRestaurant(Restaurant restaurant) {
		try {
			return toResponse(restaurantRepository.saveAndFlush(restaurant));
		} catch (DataIntegrityViolationException exception) {
			throw new ResourceConflictException("A restaurant with this email already exists");
		}
	}
}

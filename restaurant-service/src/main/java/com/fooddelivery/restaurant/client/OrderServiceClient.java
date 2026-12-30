package com.fooddelivery.restaurant.client;

import com.fooddelivery.restaurant.dto.OrderResponse;

import java.util.List;
import java.util.UUID;

public interface OrderServiceClient {

	List<OrderResponse> getIncomingOrders(UUID restaurantId);

	OrderResponse acceptOrder(UUID restaurantId, UUID orderId);

	OrderResponse rejectOrder(UUID restaurantId, UUID orderId, String reason);

	OrderResponse markPreparing(UUID restaurantId, UUID orderId);

	OrderResponse markReady(UUID restaurantId, UUID orderId);
}

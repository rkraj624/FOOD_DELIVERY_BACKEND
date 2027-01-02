package com.fooddelivery.restaurant.client;

import com.fooddelivery.restaurant.dto.OrderResponse;
import com.fooddelivery.restaurant.exception.InvalidOrderTransitionException;
import com.fooddelivery.restaurant.exception.OrderNotFoundException;
import com.fooddelivery.restaurant.exception.OrderServiceUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Component
public class RestOrderServiceClient implements OrderServiceClient {

	private final RestClient restClient;

	public RestOrderServiceClient(RestClient.Builder builder,
			@Value("${order-service.base-url}") String baseUrl) {
		this.restClient = builder.baseUrl(baseUrl).build();
	}

	@Override
	public List<OrderResponse> getIncomingOrders(UUID restaurantId) {
		return callOrderService(() -> {
			RestClient.RequestHeadersSpec<?> req = restClient.get()
					.uri("/api/v1/orders/restaurants/{restaurantId}", restaurantId);
			forwardAuthHeader(req);
			OrderResponse[] orders = req.retrieve().body(OrderResponse[].class);
			if (orders == null) {
				throw new OrderServiceUnavailableException("OrderService returned an empty order list response", null);
			}
			return Arrays.asList(orders);
		}, restaurantId);
	}

	@Override
	public OrderResponse acceptOrder(UUID restaurantId, UUID orderId) {
		return updateOrder(restaurantId, orderId, "/accept", null);
	}

	@Override
	public OrderResponse rejectOrder(UUID restaurantId, UUID orderId, String reason) {
		return updateOrder(restaurantId, orderId, "/reject", new RejectOrderPayload(reason));
	}

	@Override
	public OrderResponse markPreparing(UUID restaurantId, UUID orderId) {
		return updateOrder(restaurantId, orderId, "/preparing", null);
	}

	@Override
	public OrderResponse markReady(UUID restaurantId, UUID orderId) {
		return updateOrder(restaurantId, orderId, "/ready", null);
	}

	private OrderResponse updateOrder(UUID restaurantId, UUID orderId, String action, Object body) {
		return callOrderService(() -> {
			RestClient.RequestBodySpec request = restClient.patch()
					.uri("/api/v1/orders/{orderId}" + action, orderId);
			forwardAuthHeader(request);
			if (body != null) {
				request.body(body);
			}
			return request.retrieve().body(OrderResponse.class);
		}, orderId);
	}

	private void forwardAuthHeader(RestClient.RequestHeadersSpec<?> request) {
		if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
			String auth = attrs.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
			if (auth != null && !auth.isBlank()) {
				request.header(HttpHeaders.AUTHORIZATION, auth);
			}
		}
	}

	private <T> T callOrderService(java.util.function.Supplier<T> request, UUID resourceId) {
		try {
			return request.get();
		} catch (RestClientResponseException exception) {
			HttpStatusCode status = exception.getStatusCode();
			if (status.value() == 401 || status.value() == 403) {
				throw new ResponseStatusException(HttpStatus.valueOf(status.value()),
						"OrderService rejected caller authorization", exception);
			}
			if (status.value() == 404) {
				throw new OrderNotFoundException(resourceId);
			}
			if (status.value() == 409 || status.value() == 400) {
				throw new InvalidOrderTransitionException(resourceId, exception.getStatusText());
			}
			throw new OrderServiceUnavailableException("OrderService returned HTTP " + status.value(), exception);
		} catch (RestClientException exception) {
			throw new OrderServiceUnavailableException("Could not communicate with OrderService", exception);
		}
	}

	private record RejectOrderPayload(String reason) {
	}
}

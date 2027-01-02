package com.fooddelivery.menu.client;

import com.fooddelivery.menu.client.dto.RestaurantOwnershipResponse;
import com.fooddelivery.menu.config.AppProperties;
import com.fooddelivery.menu.exception.ForbiddenOperationException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
import com.fooddelivery.menu.exception.UpstreamServiceException;
import com.fooddelivery.menu.security.CurrentUserProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class RestRestaurantVerificationClient implements RestaurantVerificationClient {

    private final RestClient restaurantServiceRestClient;
    private final AppProperties appProperties;
    private final CurrentUserProvider currentUserProvider;

    @Override
    public RestaurantOwnershipResponse getRestaurantOwnership(UUID restaurantId) {
        String path = appProperties.getRestaurantService().getOwnershipPath();
        try {
            RestClient.RequestHeadersSpec<?> request = restaurantServiceRestClient.get()
                    .uri(path, restaurantId);

            Optional<String> bearerToken = currentUserProvider.getCurrentBearerToken();
            if (bearerToken.isPresent()) {
                request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken.get());
            }

            RestaurantOwnershipResponse response = request.retrieve()
                    .body(RestaurantOwnershipResponse.class);

            if (response == null || !response.exists()) {
                throw new ResourceNotFoundException("Restaurant not found: " + restaurantId);
            }
            return response;
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new ResourceNotFoundException("Restaurant not found: " + restaurantId);
            }
            if (ex.getStatusCode() == HttpStatus.FORBIDDEN) {
                throw new ForbiddenOperationException("You do not have permission to manage restaurant: " + restaurantId);
            }
            log.warn("RestaurantService returned {} for restaurant {}", ex.getStatusCode(), restaurantId);
            throw new UpstreamServiceException("Failed to verify restaurant ownership", ex);
        } catch (HttpServerErrorException | ResourceAccessException ex) {
            log.error("RestaurantService unavailable while verifying restaurant {}: {}", restaurantId, ex.getMessage());
            throw new UpstreamServiceException("RestaurantService is unavailable", ex);
        }
    }
}

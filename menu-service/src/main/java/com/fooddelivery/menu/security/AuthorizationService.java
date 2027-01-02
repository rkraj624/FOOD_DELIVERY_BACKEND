package com.fooddelivery.menu.security;

import com.fooddelivery.menu.client.RestaurantVerificationClient;
import com.fooddelivery.menu.client.dto.RestaurantOwnershipResponse;
import com.fooddelivery.menu.exception.ForbiddenOperationException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
import com.fooddelivery.menu.exception.UpstreamServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthorizationService {

    private final CurrentUserProvider currentUserProvider;
    private final RestaurantVerificationClient restaurantVerificationClient;

    public void requireRestaurantExistsAndCanManage(UUID restaurantId) {
        RestaurantOwnershipResponse ownership = restaurantVerificationClient.getRestaurantOwnership(restaurantId);
        if (currentUserProvider.isAdmin()) {
            return;
        }
        if (!currentUserProvider.isRestaurantOwner()) {
            throw new ForbiddenOperationException("Only RESTAURANT_OWNER or ADMIN can manage restaurant menus");
        }
        UUID userId = currentUserProvider.requireCurrentUserId();
        if (ownership.ownerId() == null || !ownership.ownerId().equals(userId)) {
            throw new ForbiddenOperationException("You do not own restaurant: " + restaurantId);
        }
    }

    public void requireCanManageRestaurant(UUID restaurantId) {
        if (currentUserProvider.isAdmin()) {
            return;
        }
        if (!currentUserProvider.isRestaurantOwner()) {
            throw new ForbiddenOperationException("Only RESTAURANT_OWNER or ADMIN can manage restaurant menus");
        }
        UUID userId = currentUserProvider.requireCurrentUserId();
        RestaurantOwnershipResponse ownership = restaurantVerificationClient.getRestaurantOwnership(restaurantId);
        if (ownership.ownerId() == null || !ownership.ownerId().equals(userId)) {
            throw new ForbiddenOperationException("You do not own restaurant: " + restaurantId);
        }
    }

    public boolean hasManagementView(UUID restaurantId) {
        if (!currentUserProvider.isAuthenticated()) {
            return false;
        }
        if (currentUserProvider.isAdmin()) {
            return true;
        }
        if (!currentUserProvider.isRestaurantOwner()) {
            return false;
        }
        return currentUserProvider.getCurrentUserId()
                .map(userId -> isOwnerSafe(restaurantId, userId))
                .orElse(false);
    }

    private boolean isOwnerSafe(UUID restaurantId, UUID userId) {
        try {
            RestaurantOwnershipResponse ownership = restaurantVerificationClient.getRestaurantOwnership(restaurantId);
            return ownership.ownerId() != null && ownership.ownerId().equals(userId);
        } catch (ResourceNotFoundException | ForbiddenOperationException | UpstreamServiceException ex) {
            log.debug("Falling back to public view for restaurant {}: {}", restaurantId, ex.getMessage());
            return false;
        }
    }
}

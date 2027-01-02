package com.fooddelivery.menu.service;

import com.fooddelivery.menu.dto.request.CreateMenuItemRequest;
import com.fooddelivery.menu.dto.request.UpdateAvailabilityRequest;
import com.fooddelivery.menu.dto.request.UpdateMenuItemRequest;
import com.fooddelivery.menu.dto.response.MenuItemLookupResponse;
import com.fooddelivery.menu.dto.response.MenuItemResponse;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;
import com.fooddelivery.menu.exception.BusinessException;
import com.fooddelivery.menu.exception.ConflictException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
import com.fooddelivery.menu.repository.MenuCategoryRepository;
import com.fooddelivery.menu.repository.MenuItemRepository;
import com.fooddelivery.menu.security.AuthorizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MenuItemService {

    private final MenuCategoryRepository categoryRepository;
    private final MenuItemRepository itemRepository;
    private final AuthorizationService authorizationService;

    @Transactional
    public MenuItemResponse createItem(UUID categoryId, CreateMenuItemRequest request) {
        MenuCategory category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found: " + categoryId));
        UUID restaurantId = category.getMenu().getRestaurantId();
        authorizationService.requireCanManageRestaurant(restaurantId);

        BigDecimal normalizedPrice = normalizeAndValidatePrice(request.price());

        MenuItem item = MenuItem.builder()
                .category(category)
                .restaurantId(restaurantId)
                .name(request.name().trim())
                .description(trimToNull(request.description()))
                .price(normalizedPrice)
                .imageUrl(trimToNull(request.imageUrl()))
                .vegetarian(Boolean.TRUE.equals(request.isVegetarian()))
                .available(request.isAvailable() == null || request.isAvailable())
                .active(true)
                .displayOrder(request.displayOrder() == null ? 0 : request.displayOrder())
                .build();

        return MenuItemResponse.from(itemRepository.save(item));
    }

    @Transactional(readOnly = true)
    public List<MenuItemResponse> listItemsByCategory(UUID categoryId) {
        MenuCategory category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found: " + categoryId));
        UUID restaurantId = category.getMenu().getRestaurantId();
        boolean includeAll = authorizationService.hasManagementView(restaurantId);
        if (!includeAll && (category.getMenu().getStatus() != MenuStatus.PUBLISHED || !category.isActive())) {
            throw new ResourceNotFoundException("Category not found: " + categoryId);
        }

        List<MenuItem> items = includeAll
                ? itemRepository.findByCategory_IdOrderByDisplayOrderAscCreatedAtAscIdAsc(categoryId)
                : itemRepository.findByCategory_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(categoryId);
        return items.stream()
                .map(MenuItemResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public MenuItemResponse getItem(UUID itemId) {
        MenuItem item = findItemOrThrow(itemId);
        boolean includeAll = authorizationService.hasManagementView(item.getRestaurantId());
        if (!includeAll && !isPubliclyVisible(item)) {
            throw new ResourceNotFoundException("Menu item not found: " + itemId);
        }
        return MenuItemResponse.from(item);
    }

    @Transactional(readOnly = true)
    public List<MenuItemLookupResponse> lookupItems(List<UUID> itemIds) {
        return itemRepository.findByIdIn(itemIds).stream()
                .map(MenuItemLookupResponse::from)
                .toList();
    }

    @Transactional
    public MenuItemResponse updateItem(UUID itemId, UpdateMenuItemRequest request) {
        MenuItem item = findItemOrThrow(itemId);
        authorizationService.requireCanManageRestaurant(item.getRestaurantId());

        item.setName(request.name().trim());
        item.setDescription(trimToNull(request.description()));
        item.setPrice(normalizeAndValidatePrice(request.price()));
        item.setImageUrl(trimToNull(request.imageUrl()));
        item.setVegetarian(request.isVegetarian());
        if (request.displayOrder() != null) {
            item.setDisplayOrder(request.displayOrder());
        }

        return MenuItemResponse.from(itemRepository.save(item));
    }

    @Transactional
    public MenuItemResponse updateAvailability(UUID itemId, UpdateAvailabilityRequest request) {
        MenuItem item = findItemOrThrow(itemId);
        authorizationService.requireCanManageRestaurant(item.getRestaurantId());

        if (!item.isActive()) {
            throw new ConflictException("ITEM_ARCHIVED", "Cannot change availability of an archived menu item");
        }

        item.setAvailable(request.available());
        return MenuItemResponse.from(itemRepository.save(item));
    }

    @Transactional
    public void deactivateItem(UUID itemId) {
        MenuItem item = findItemOrThrow(itemId);
        authorizationService.requireCanManageRestaurant(item.getRestaurantId());

        item.setActive(false);
        item.setAvailable(false);
        itemRepository.save(item);
    }

    private MenuItem findItemOrThrow(UUID itemId) {
        return itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("Menu item not found: " + itemId));
    }

    private boolean isPubliclyVisible(MenuItem item) {
        return item.isActive()
                && item.getCategory().isActive()
                && item.getCategory().getMenu().getStatus() == MenuStatus.PUBLISHED;
    }

    private BigDecimal normalizeAndValidatePrice(BigDecimal price) {
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("INVALID_PRICE", "Price must be greater than zero");
        }
        return price.setScale(2, RoundingMode.HALF_UP);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

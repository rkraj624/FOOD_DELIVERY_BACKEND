package com.fooddelivery.menu.service;

import com.fooddelivery.menu.dto.request.CreateMenuRequest;
import com.fooddelivery.menu.dto.request.UpdateMenuRequest;
import com.fooddelivery.menu.dto.response.MenuDetailsResponse;
import com.fooddelivery.menu.dto.response.MenuItemResponse;
import com.fooddelivery.menu.dto.response.MenuResponse;
import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;
import com.fooddelivery.menu.exception.ConflictException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
import com.fooddelivery.menu.repository.MenuCategoryRepository;
import com.fooddelivery.menu.repository.MenuItemRepository;
import com.fooddelivery.menu.repository.MenuRepository;
import com.fooddelivery.menu.security.AuthorizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class MenuService {

    private final MenuRepository menuRepository;
    private final MenuCategoryRepository categoryRepository;
    private final MenuItemRepository itemRepository;
    private final AuthorizationService authorizationService;

    @Transactional
    public MenuResponse createMenu(UUID restaurantId, CreateMenuRequest request) {
        authorizationService.requireRestaurantExistsAndCanManage(restaurantId);

        Menu menu = Menu.builder()
                .restaurantId(restaurantId)
                .name(request.name().trim())
                .description(trimToNull(request.description()))
                .status(MenuStatus.DRAFT)
                .build();

        Menu saved = menuRepository.save(menu);
        return MenuResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<MenuResponse> listMenus(UUID restaurantId) {
        boolean includeAll = authorizationService.hasManagementView(restaurantId);
        List<Menu> menus = includeAll
                ? menuRepository.findByRestaurantIdOrderByCreatedAtAscIdAsc(restaurantId)
                : menuRepository.findByRestaurantIdAndStatusOrderByCreatedAtAscIdAsc(restaurantId, MenuStatus.PUBLISHED);
        return menus.stream()
                .map(MenuResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public MenuDetailsResponse getMenuDetails(UUID menuId) {
        Menu menu = findMenuOrThrow(menuId);
        boolean includeAll = authorizationService.hasManagementView(menu.getRestaurantId());
        if (!includeAll && menu.getStatus() != MenuStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Menu not found: " + menuId);
        }

        List<MenuCategory> categories = includeAll
                ? categoryRepository.findByMenu_IdOrderByDisplayOrderAscCreatedAtAscIdAsc(menuId)
                : categoryRepository.findByMenu_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(menuId);

        Map<UUID, List<MenuItemResponse>> itemsByCategory;
        if (categories.isEmpty()) {
            itemsByCategory = Collections.emptyMap();
        } else {
            List<UUID> categoryIds = categories.stream().map(MenuCategory::getId).toList();
            List<MenuItem> items = includeAll
                    ? itemRepository.findByCategory_IdInOrderByDisplayOrderAscCreatedAtAscIdAsc(categoryIds)
                    : itemRepository.findByCategory_IdInAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(categoryIds);

            itemsByCategory = items.stream()
                    .collect(Collectors.groupingBy(
                            item -> item.getCategory().getId(),
                            Collectors.mapping(MenuItemResponse::from, Collectors.toList())
                    ));
        }

        List<MenuDetailsResponse.CategoryWithItemsResponse> categoryResponses = categories.stream()
                .map(category -> new MenuDetailsResponse.CategoryWithItemsResponse(
                        category.getId(),
                        menu.getId(),
                        category.getName(),
                        category.getDescription(),
                        category.getDisplayOrder(),
                        category.isActive(),
                        itemsByCategory.getOrDefault(category.getId(), List.of())
                ))
                .toList();

        return new MenuDetailsResponse(
                menu.getId(),
                menu.getRestaurantId(),
                menu.getName(),
                menu.getDescription(),
                menu.getStatus(),
                menu.getCreatedAt(),
                menu.getUpdatedAt(),
                categoryResponses
        );
    }

    @Transactional
    public MenuResponse updateMenu(UUID menuId, UpdateMenuRequest request) {
        Menu menu = findMenuOrThrow(menuId);
        authorizationService.requireCanManageRestaurant(menu.getRestaurantId());

        if (request.status() == MenuStatus.PUBLISHED) {
            // Serialize concurrent publish attempts for the same restaurant by locking all its menus
            boolean otherPublished = menuRepository.findByRestaurantIdForUpdate(menu.getRestaurantId()).stream()
                    .anyMatch(m -> !m.getId().equals(menu.getId()) && m.getStatus() == MenuStatus.PUBLISHED);
            if (otherPublished) {
                throw new ConflictException("MENU_ALREADY_PUBLISHED", "Restaurant already has another published menu");
            }
        }

        menu.setName(request.name().trim());
        menu.setDescription(trimToNull(request.description()));
        menu.setStatus(request.status());

        return MenuResponse.from(menuRepository.save(menu));
    }

    public Menu findMenuOrThrow(UUID menuId) {
        return menuRepository.findById(menuId)
                .orElseThrow(() -> new ResourceNotFoundException("Menu not found: " + menuId));
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

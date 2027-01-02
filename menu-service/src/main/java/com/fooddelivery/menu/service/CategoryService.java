package com.fooddelivery.menu.service;

import com.fooddelivery.menu.dto.request.CreateCategoryRequest;
import com.fooddelivery.menu.dto.request.UpdateCategoryRequest;
import com.fooddelivery.menu.dto.response.CategoryResponse;
import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.enums.MenuStatus;
import com.fooddelivery.menu.exception.ConflictException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
import com.fooddelivery.menu.repository.MenuCategoryRepository;
import com.fooddelivery.menu.repository.MenuRepository;
import com.fooddelivery.menu.security.AuthorizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final MenuRepository menuRepository;
    private final MenuCategoryRepository categoryRepository;
    private final AuthorizationService authorizationService;

    @Transactional
    public CategoryResponse createCategory(UUID menuId, CreateCategoryRequest request) {
        Menu menu = menuRepository.findById(menuId)
                .orElseThrow(() -> new ResourceNotFoundException("Menu not found: " + menuId));
        authorizationService.requireCanManageRestaurant(menu.getRestaurantId());

        String normalizedName = MenuCategory.normalizeName(request.name());
        if (categoryRepository.existsByMenu_IdAndNormalizedName(menuId, normalizedName)) {
            throw new ConflictException("DUPLICATE_CATEGORY", "Category already exists in this menu: " + request.name().trim());
        }

        MenuCategory category = MenuCategory.builder()
                .menu(menu)
                .name(request.name().trim())
                .normalizedName(normalizedName)
                .description(trimToNull(request.description()))
                .displayOrder(request.displayOrder() == null ? 0 : request.displayOrder())
                .active(true)
                .build();

        return CategoryResponse.from(categoryRepository.save(category));
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> listCategories(UUID menuId) {
        Menu menu = menuRepository.findById(menuId)
                .orElseThrow(() -> new ResourceNotFoundException("Menu not found: " + menuId));
        boolean includeAll = authorizationService.hasManagementView(menu.getRestaurantId());
        if (!includeAll && menu.getStatus() != MenuStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Menu not found: " + menuId);
        }

        List<MenuCategory> categories = includeAll
                ? categoryRepository.findByMenu_IdOrderByDisplayOrderAscCreatedAtAscIdAsc(menuId)
                : categoryRepository.findByMenu_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(menuId);
        return categories.stream()
                .map(CategoryResponse::from)
                .toList();
    }

    @Transactional
    public CategoryResponse updateCategory(UUID categoryId, UpdateCategoryRequest request) {
        MenuCategory category = findCategoryOrThrow(categoryId);
        authorizationService.requireCanManageRestaurant(category.getMenu().getRestaurantId());

        String normalizedName = MenuCategory.normalizeName(request.name());
        if (categoryRepository.existsByMenu_IdAndNormalizedNameAndIdNot(category.getMenu().getId(), normalizedName, categoryId)) {
            throw new ConflictException("DUPLICATE_CATEGORY", "Category already exists in this menu: " + request.name().trim());
        }

        category.setName(request.name().trim());
        category.setNormalizedName(normalizedName);
        category.setDescription(trimToNull(request.description()));
        if (request.displayOrder() != null) {
            category.setDisplayOrder(request.displayOrder());
        }
        category.setActive(request.active());

        return CategoryResponse.from(categoryRepository.save(category));
    }

    @Transactional
    public void deactivateCategory(UUID categoryId) {
        MenuCategory category = findCategoryOrThrow(categoryId);
        authorizationService.requireCanManageRestaurant(category.getMenu().getRestaurantId());
        category.setActive(false);
        categoryRepository.save(category);
    }

    public MenuCategory findCategoryOrThrow(UUID categoryId) {
        return categoryRepository.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found: " + categoryId));
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

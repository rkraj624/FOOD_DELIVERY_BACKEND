package com.fooddelivery.menu.service;

import com.fooddelivery.menu.dto.request.CreateCategoryRequest;
import com.fooddelivery.menu.dto.request.CreateMenuItemRequest;
import com.fooddelivery.menu.dto.request.UpdateAvailabilityRequest;
import com.fooddelivery.menu.dto.response.CategoryResponse;
import com.fooddelivery.menu.dto.response.MenuItemResponse;
import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;
import com.fooddelivery.menu.exception.BusinessException;
import com.fooddelivery.menu.exception.ConflictException;
import com.fooddelivery.menu.repository.MenuCategoryRepository;
import com.fooddelivery.menu.repository.MenuItemRepository;
import com.fooddelivery.menu.repository.MenuRepository;
import com.fooddelivery.menu.security.AuthorizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CategoryAndItemServiceTest {

    @Mock
    private MenuRepository menuRepository;
    @Mock
    private MenuCategoryRepository categoryRepository;
    @Mock
    private MenuItemRepository itemRepository;
    @Mock
    private AuthorizationService authorizationService;

    @InjectMocks
    private CategoryService categoryService;

    @InjectMocks
    private MenuItemService menuItemService;

    @Test
    void createCategoryRejectsDuplicateNormalizedName() {
        UUID menuId = UUID.randomUUID();
        Menu menu = Menu.builder().id(menuId).restaurantId(UUID.randomUUID()).status(MenuStatus.DRAFT).build();
        when(menuRepository.findById(menuId)).thenReturn(Optional.of(menu));
        when(categoryRepository.existsByMenu_IdAndNormalizedName(menuId, "starters")).thenReturn(true);

        assertThatThrownBy(() -> categoryService.createCategory(menuId, new CreateCategoryRequest("  Starters ", null, 1)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deactivateCategoryPerformsSoftDelete() {
        UUID categoryId = UUID.randomUUID();
        Menu menu = Menu.builder().id(UUID.randomUUID()).restaurantId(UUID.randomUUID()).build();
        MenuCategory category = MenuCategory.builder().id(categoryId).menu(menu).name("Drinks").active(true).build();
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(category));

        categoryService.deactivateCategory(categoryId);

        assertThat(category.isActive()).isFalse();
        verify(categoryRepository).save(category);
    }

    @Test
    void createCategorySetsDefaults() {
        UUID menuId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        Menu menu = Menu.builder().id(menuId).restaurantId(UUID.randomUUID()).build();
        when(menuRepository.findById(menuId)).thenReturn(Optional.of(menu));
        when(categoryRepository.existsByMenu_IdAndNormalizedName(menuId, "desserts")).thenReturn(false);
        when(categoryRepository.save(any(MenuCategory.class))).thenAnswer(inv -> {
            MenuCategory c = inv.getArgument(0);
            c.setId(categoryId);
            return c;
        });

        CategoryResponse response = categoryService.createCategory(menuId, new CreateCategoryRequest("Desserts", null, null));
        assertThat(response.id()).isEqualTo(categoryId);
        assertThat(response.displayOrder()).isZero();
        assertThat(response.active()).isTrue();
    }

    @Test
    void createItemInheritsRestaurantIdFromMenuAndNormalizesPrice() {
        UUID restaurantId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        Menu menu = Menu.builder().id(UUID.randomUUID()).restaurantId(restaurantId).status(MenuStatus.PUBLISHED).build();
        MenuCategory category = MenuCategory.builder().id(categoryId).menu(menu).name("Mains").active(true).build();

        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(category));
        when(itemRepository.save(any(MenuItem.class))).thenAnswer(inv -> {
            MenuItem i = inv.getArgument(0);
            i.setId(itemId);
            return i;
        });

        MenuItemResponse response = menuItemService.createItem(categoryId,
                new CreateMenuItemRequest(" Paneer Tikka ", "Spicy", new BigDecimal("250.5"), null, true, true, 2));

        assertThat(response.id()).isEqualTo(itemId);
        assertThat(response.restaurantId()).isEqualTo(restaurantId);
        assertThat(response.price()).isEqualByComparingTo("250.50");
        assertThat(response.active()).isTrue();
    }

    @Test
    void createItemRejectsZeroPrice() {
        UUID categoryId = UUID.randomUUID();
        Menu menu = Menu.builder().id(UUID.randomUUID()).restaurantId(UUID.randomUUID()).build();
        MenuCategory category = MenuCategory.builder().id(categoryId).menu(menu).name("Mains").active(true).build();
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(category));

        assertThatThrownBy(() -> menuItemService.createItem(categoryId,
                new CreateMenuItemRequest("Free", null, BigDecimal.ZERO, null, true, true, 0)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void updateAvailabilityRejectsArchivedItem() {
        UUID itemId = UUID.randomUUID();
        MenuItem archived = MenuItem.builder()
                .id(itemId)
                .restaurantId(UUID.randomUUID())
                .active(false)
                .available(false)
                .build();
        when(itemRepository.findById(itemId)).thenReturn(Optional.of(archived));

        assertThatThrownBy(() -> menuItemService.updateAvailability(itemId, new UpdateAvailabilityRequest(true)))
                .isInstanceOf(ConflictException.class);
    }
}

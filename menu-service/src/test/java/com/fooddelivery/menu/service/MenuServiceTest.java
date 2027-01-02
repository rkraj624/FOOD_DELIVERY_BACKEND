package com.fooddelivery.menu.service;

import com.fooddelivery.menu.dto.request.CreateMenuRequest;
import com.fooddelivery.menu.dto.request.UpdateMenuRequest;
import com.fooddelivery.menu.dto.response.MenuDetailsResponse;
import com.fooddelivery.menu.dto.response.MenuResponse;
import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;
import com.fooddelivery.menu.exception.ConflictException;
import com.fooddelivery.menu.exception.ForbiddenOperationException;
import com.fooddelivery.menu.exception.ResourceNotFoundException;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MenuServiceTest {

    @Mock
    private MenuRepository menuRepository;
    @Mock
    private MenuCategoryRepository categoryRepository;
    @Mock
    private MenuItemRepository itemRepository;
    @Mock
    private AuthorizationService authorizationService;

    @InjectMocks
    private MenuService menuService;

    @Test
    void createMenuPersistsDraftMenu() {
        UUID restaurantId = UUID.randomUUID();
        UUID menuId = UUID.randomUUID();
        when(menuRepository.save(any(Menu.class))).thenAnswer(inv -> {
            Menu m = inv.getArgument(0);
            m.setId(menuId);
            m.setCreatedAt(Instant.now());
            m.setUpdatedAt(Instant.now());
            return m;
        });

        MenuResponse response = menuService.createMenu(restaurantId, new CreateMenuRequest("  Main Menu  ", "  All day  "));

        assertThat(response.id()).isEqualTo(menuId);
        assertThat(response.restaurantId()).isEqualTo(restaurantId);
        assertThat(response.name()).isEqualTo("Main Menu");
        assertThat(response.description()).isEqualTo("All day");
        assertThat(response.status()).isEqualTo(MenuStatus.DRAFT);
        verify(authorizationService).requireRestaurantExistsAndCanManage(restaurantId);
    }

    @Test
    void createMenuPropagatesForbiddenWhenNotOwner() {
        UUID restaurantId = UUID.randomUUID();
        doThrow(new ForbiddenOperationException("not owner"))
                .when(authorizationService).requireRestaurantExistsAndCanManage(restaurantId);

        assertThatThrownBy(() -> menuService.createMenu(restaurantId, new CreateMenuRequest("Menu", null)))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(menuRepository, never()).save(any());
    }

    @Test
    void updateMenuRejectsSecondPublishedMenu() {
        UUID restaurantId = UUID.randomUUID();
        UUID menuId = UUID.randomUUID();
        Menu existing = Menu.builder()
                .id(menuId)
                .restaurantId(restaurantId)
                .name("Draft Menu")
                .status(MenuStatus.DRAFT)
                .build();

        Menu otherPublished = Menu.builder()
                .id(UUID.randomUUID())
                .restaurantId(restaurantId)
                .name("Existing Published")
                .status(MenuStatus.PUBLISHED)
                .build();
        when(menuRepository.findById(menuId)).thenReturn(Optional.of(existing));
        when(menuRepository.findByRestaurantIdForUpdate(restaurantId)).thenReturn(List.of(existing, otherPublished));

        assertThatThrownBy(() -> menuService.updateMenu(menuId, new UpdateMenuRequest("Dinner", null, MenuStatus.PUBLISHED)))
                .isInstanceOf(ConflictException.class);
        verify(menuRepository, never()).save(any());
    }

    @Test
    void getMenuDetailsHidesDraftMenuFromPublic() {
        UUID menuId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Menu draft = Menu.builder()
                .id(menuId)
                .restaurantId(restaurantId)
                .name("Secret Draft")
                .status(MenuStatus.DRAFT)
                .build();
        when(menuRepository.findById(menuId)).thenReturn(Optional.of(draft));
        when(authorizationService.hasManagementView(restaurantId)).thenReturn(false);

        assertThatThrownBy(() -> menuService.getMenuDetails(menuId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getMenuDetailsReturnsActiveCategoriesAndItemsForPublic() {
        UUID menuId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID catId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();

        Menu menu = Menu.builder()
                .id(menuId)
                .restaurantId(restaurantId)
                .name("Published")
                .status(MenuStatus.PUBLISHED)
                .build();
        MenuCategory category = MenuCategory.builder()
                .id(catId)
                .menu(menu)
                .name("Starters")
                .displayOrder(1)
                .active(true)
                .build();
        MenuItem item = MenuItem.builder()
                .id(itemId)
                .category(category)
                .restaurantId(restaurantId)
                .name("Spring Rolls")
                .price(new BigDecimal("199.00"))
                .vegetarian(true)
                .available(false)
                .active(true)
                .displayOrder(1)
                .build();

        when(menuRepository.findById(menuId)).thenReturn(Optional.of(menu));
        when(authorizationService.hasManagementView(restaurantId)).thenReturn(false);
        when(categoryRepository.findByMenu_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(menuId))
                .thenReturn(List.of(category));
        when(itemRepository.findByCategory_IdInAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(List.of(catId)))
                .thenReturn(List.of(item));

        MenuDetailsResponse details = menuService.getMenuDetails(menuId);

        assertThat(details.categories()).hasSize(1);
        assertThat(details.categories().getFirst().items()).hasSize(1);
        assertThat(details.categories().getFirst().items().getFirst().isAvailable()).isFalse();
    }
}

package com.fooddelivery.menu.repository;

import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.entity.MenuCategory;
import com.fooddelivery.menu.entity.MenuItem;
import com.fooddelivery.menu.enums.MenuStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class MenuRepositoryIntegrationTest {

    @Autowired
    private MenuRepository menuRepository;
    @Autowired
    private MenuCategoryRepository categoryRepository;
    @Autowired
    private MenuItemRepository itemRepository;

    @Test
    void persistsUuidBinaryAndReturnsDeterministicOrdering() {
        UUID restaurantId = UUID.randomUUID();
        Menu menu = menuRepository.saveAndFlush(Menu.builder()
                .restaurantId(restaurantId)
                .name("Dinner Menu")
                .description("Evening specials")
                .status(MenuStatus.PUBLISHED)
                .build());

        MenuCategory desserts = categoryRepository.saveAndFlush(MenuCategory.builder()
                .menu(menu)
                .name("Desserts")
                .displayOrder(2)
                .active(true)
                .build());
        MenuCategory starters = categoryRepository.saveAndFlush(MenuCategory.builder()
                .menu(menu)
                .name("Starters")
                .displayOrder(1)
                .active(true)
                .build());

        MenuItem itemB = itemRepository.saveAndFlush(MenuItem.builder()
                .category(starters)
                .restaurantId(restaurantId)
                .name("Soup")
                .price(new BigDecimal("120.00"))
                .vegetarian(true)
                .available(true)
                .active(true)
                .displayOrder(2)
                .build());
        MenuItem itemA = itemRepository.saveAndFlush(MenuItem.builder()
                .category(starters)
                .restaurantId(restaurantId)
                .name("Bruschetta")
                .price(new BigDecimal("180.50"))
                .vegetarian(true)
                .available(true)
                .active(true)
                .displayOrder(1)
                .build());

        List<MenuCategory> orderedCategories = categoryRepository.findByMenu_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(menu.getId());
        assertThat(orderedCategories).extracting(MenuCategory::getId)
                .containsExactly(starters.getId(), desserts.getId());

        List<MenuItem> orderedItems = itemRepository.findByCategory_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(starters.getId());
        assertThat(orderedItems).extracting(MenuItem::getId)
                .containsExactly(itemA.getId(), itemB.getId());
        assertThat(orderedItems.getFirst().getPrice()).isEqualByComparingTo("180.50");
        assertThat(orderedItems.getFirst().getRestaurantId()).isEqualTo(restaurantId);
    }

    @Test
    void enforcesUniqueNormalizedCategoryNamePerMenu() {
        Menu menu = menuRepository.saveAndFlush(Menu.builder()
                .restaurantId(UUID.randomUUID())
                .name("Lunch Menu")
                .status(MenuStatus.DRAFT)
                .build());

        categoryRepository.saveAndFlush(MenuCategory.builder()
                .menu(menu)
                .name("Starters")
                .displayOrder(1)
                .active(true)
                .build());

        MenuCategory duplicate = MenuCategory.builder()
                .menu(menu)
                .name("  starters  ")
                .displayOrder(2)
                .active(true)
                .build();

        assertThatThrownBy(() -> categoryRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

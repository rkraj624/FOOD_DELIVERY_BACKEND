package com.fooddelivery.menu.repository;

import com.fooddelivery.menu.entity.MenuCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MenuCategoryRepository extends JpaRepository<MenuCategory, UUID> {

    List<MenuCategory> findByMenu_IdOrderByDisplayOrderAscCreatedAtAscIdAsc(UUID menuId);

    List<MenuCategory> findByMenu_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(UUID menuId);

    boolean existsByMenu_IdAndNormalizedName(UUID menuId, String normalizedName);

    boolean existsByMenu_IdAndNormalizedNameAndIdNot(UUID menuId, String normalizedName, UUID excludedId);
}

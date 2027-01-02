package com.fooddelivery.menu.repository;

import com.fooddelivery.menu.entity.MenuItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {

    List<MenuItem> findByCategory_IdOrderByDisplayOrderAscCreatedAtAscIdAsc(UUID categoryId);

    List<MenuItem> findByCategory_IdAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(UUID categoryId);

    List<MenuItem> findByCategory_IdInOrderByDisplayOrderAscCreatedAtAscIdAsc(Collection<UUID> categoryIds);

    List<MenuItem> findByCategory_IdInAndActiveTrueOrderByDisplayOrderAscCreatedAtAscIdAsc(Collection<UUID> categoryIds);

    List<MenuItem> findByIdIn(Collection<UUID> ids);
}

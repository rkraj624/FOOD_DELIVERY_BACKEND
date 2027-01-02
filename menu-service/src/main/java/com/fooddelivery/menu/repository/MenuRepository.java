package com.fooddelivery.menu.repository;

import com.fooddelivery.menu.entity.Menu;
import com.fooddelivery.menu.enums.MenuStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MenuRepository extends JpaRepository<Menu, UUID> {

    List<Menu> findByRestaurantIdOrderByCreatedAtAscIdAsc(UUID restaurantId);

    List<Menu> findByRestaurantIdAndStatusOrderByCreatedAtAscIdAsc(UUID restaurantId, MenuStatus status);

    boolean existsByRestaurantIdAndStatus(UUID restaurantId, MenuStatus status);

    boolean existsByRestaurantIdAndStatusAndIdNot(UUID restaurantId, MenuStatus status, UUID excludedId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select m from Menu m where m.restaurantId = :restaurantId")
    List<Menu> findByRestaurantIdForUpdate(@org.springframework.data.repository.query.Param("restaurantId") UUID restaurantId);
}

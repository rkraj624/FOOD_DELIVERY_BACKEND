package com.fooddelivery.restaurant.repository;

import com.fooddelivery.restaurant.entity.Restaurant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {

	boolean existsByEmailAndDeletedAtIsNull(String email);

	Optional<Restaurant> findByIdAndDeletedAtIsNull(UUID id);

	Page<Restaurant> findAllByDeletedAtIsNull(Pageable pageable);
}

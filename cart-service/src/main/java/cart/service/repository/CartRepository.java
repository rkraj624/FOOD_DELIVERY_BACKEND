package cart.service.repository;

import cart.service.entity.Cart;
import cart.service.enums.CartStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CartRepository extends JpaRepository<Cart, UUID> {

    Optional<Cart> findFirstByUserIdAndRestaurantIdAndStatusOrderByUpdatedAtDesc(
            UUID userId, UUID restaurantId, CartStatus status);

    List<Cart> findByUserIdAndStatusOrderByUpdatedAtDesc(UUID userId, CartStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cart c where c.id = :id")
    Optional<Cart> findByIdForUpdate(@Param("id") UUID id);
}

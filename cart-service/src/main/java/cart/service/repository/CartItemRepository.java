package cart.service.repository;

import cart.service.entity.CartItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CartItemRepository extends JpaRepository<CartItem, UUID> {

    Optional<CartItem> findByCart_IdAndMenuItemId(UUID cartId, UUID menuItemId);

    Optional<CartItem> findByIdAndCart_Id(UUID itemId, UUID cartId);
}

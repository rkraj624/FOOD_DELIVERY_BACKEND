package cart.service.cache;

import cart.service.dto.response.CartResponse;

import java.util.Optional;
import java.util.UUID;

public interface CartCacheService {

    Optional<CartResponse> get(UUID userId, UUID cartId);

    void put(CartResponse cart);

    void evict(UUID userId, UUID cartId);
}

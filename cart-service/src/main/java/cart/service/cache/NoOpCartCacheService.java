package cart.service.cache;

import cart.service.dto.response.CartResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "app.cart.cache.enabled", havingValue = "false", matchIfMissing = true)
public class NoOpCartCacheService implements CartCacheService {

    @Override
    public Optional<CartResponse> get(UUID userId, UUID cartId) {
        return Optional.empty();
    }

    @Override
    public void put(CartResponse cart) {
        // caching disabled
    }

    @Override
    public void evict(UUID userId, UUID cartId) {
        // caching disabled
    }
}

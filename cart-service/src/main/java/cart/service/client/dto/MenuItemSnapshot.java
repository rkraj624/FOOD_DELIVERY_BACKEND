package cart.service.client.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record MenuItemSnapshot(
        UUID itemId,
        UUID restaurantId,
        String name,
        BigDecimal currentPrice,
        boolean available,
        boolean active
) {
}

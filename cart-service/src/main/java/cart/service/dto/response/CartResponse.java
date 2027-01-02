package cart.service.dto.response;

import cart.service.enums.CartStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CartResponse(
        UUID id,
        UUID userId,
        UUID restaurantId,
        CartStatus status,
        List<CartItemResponse> items,
        BigDecimal subtotal,
        int itemCount,
        Instant createdAt,
        Instant updatedAt
) {
}

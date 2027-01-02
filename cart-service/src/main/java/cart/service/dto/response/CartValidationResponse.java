package cart.service.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CartValidationResponse(
        boolean valid,
        List<PriceChange> priceChangedItems,
        List<UUID> unavailableItems,
        BigDecimal subtotal,
        String message
) {
    public record PriceChange(
            UUID menuItemId,
            String itemName,
            BigDecimal previousPrice,
            BigDecimal currentPrice
    ) {
    }
}

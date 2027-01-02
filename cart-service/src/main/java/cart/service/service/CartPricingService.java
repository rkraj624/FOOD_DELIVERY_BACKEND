package cart.service.service;

import cart.service.dto.response.CartItemResponse;
import cart.service.entity.Cart;
import cart.service.entity.CartItem;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
public class CartPricingService {

    public BigDecimal lineTotal(BigDecimal unitPrice, int quantity) {
        return unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal subtotal(Cart cart) {
        return cart.getItems().stream()
                .map(item -> lineTotal(item.getUnitPrice(), item.getQuantity()))
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
    }

    public List<CartItemResponse> toItemResponses(Cart cart) {
        return cart.getItems().stream()
                .map(this::toItemResponse)
                .toList();
    }

    public int totalItemCount(Cart cart) {
        return cart.getItems().stream().mapToInt(CartItem::getQuantity).sum();
    }

    private CartItemResponse toItemResponse(CartItem item) {
        return new CartItemResponse(
                item.getId(),
                item.getMenuItemId(),
                item.getItemName(),
                item.getUnitPrice().setScale(2, RoundingMode.HALF_UP),
                item.getQuantity(),
                lineTotal(item.getUnitPrice(), item.getQuantity()));
    }
}

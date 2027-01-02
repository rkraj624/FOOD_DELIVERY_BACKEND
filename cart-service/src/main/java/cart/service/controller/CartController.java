package cart.service.controller;

import cart.service.config.OpenApiConfig;
import cart.service.dto.request.AddCartItemRequest;
import cart.service.dto.request.CreateCartRequest;
import cart.service.dto.request.UpdateCartItemRequest;
import cart.service.dto.response.CartResponse;
import cart.service.dto.response.CartValidationResponse;
import cart.service.security.CurrentUserProvider;
import cart.service.service.CartService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/v1/carts")
@RequiredArgsConstructor
@Tag(name = "Carts", description = "Customer shopping cart APIs")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class CartController {

    private final CartService cartService;
    private final CurrentUserProvider currentUserProvider;

    @PostMapping
    @Operation(summary = "Create or get the active cart for a restaurant")
    public ResponseEntity<CartResponse> createOrGetCart(@Valid @RequestBody CreateCartRequest request) {
        UUID userId = currentUserProvider.getCurrentUserId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(cartService.createOrGetActiveCart(userId, request.restaurantId()));
    }

    @GetMapping
    @Operation(summary = "List authenticated customer's active carts")
    public ResponseEntity<List<CartResponse>> listActiveCarts(
            @RequestParam(required = false) UUID restaurantId) {
        UUID userId = currentUserProvider.getCurrentUserId();
        return ResponseEntity.ok(cartService.getActiveCarts(userId, restaurantId));
    }

    @GetMapping("/{cartId}")
    @Operation(summary = "Get cart by ID")
    public ResponseEntity<CartResponse> getCart(@PathVariable UUID cartId) {
        return ResponseEntity.ok(cartService.getCart(currentUserProvider.getCurrentUserId(), cartId));
    }

    @PostMapping("/{cartId}/items")
    @Operation(summary = "Add an item or increment its quantity in the cart")
    public ResponseEntity<CartResponse> addItem(
            @PathVariable UUID cartId,
            @Valid @RequestBody AddCartItemRequest request) {
        return ResponseEntity.ok(cartService.addItem(currentUserProvider.getCurrentUserId(), cartId, request));
    }

    @PatchMapping("/{cartId}/items/{itemId}")
    @Operation(summary = "Update item quantity in the cart")
    public ResponseEntity<CartResponse> updateItem(
            @PathVariable UUID cartId,
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateCartItemRequest request) {
        return ResponseEntity.ok(cartService.updateItemQuantity(
                currentUserProvider.getCurrentUserId(), cartId, itemId, request.quantity()));
    }

    @DeleteMapping("/{cartId}/items/{itemId}")
    @Operation(summary = "Remove an item from the cart")
    public ResponseEntity<CartResponse> removeItem(@PathVariable UUID cartId, @PathVariable UUID itemId) {
        return ResponseEntity.ok(cartService.removeItem(currentUserProvider.getCurrentUserId(), cartId, itemId));
    }

    @DeleteMapping("/{cartId}/items")
    @Operation(summary = "Clear all items from the cart")
    public ResponseEntity<Void> clearCart(@PathVariable UUID cartId) {
        cartService.clearCart(currentUserProvider.getCurrentUserId(), cartId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{cartId}/validate")
    @Operation(summary = "Revalidate cart prices and availability with MenuService")
    public ResponseEntity<CartValidationResponse> validateCart(@PathVariable UUID cartId) {
        return ResponseEntity.ok(cartService.validateCart(currentUserProvider.getCurrentUserId(), cartId));
    }
}
